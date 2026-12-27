import type { IncomingMessage, Server } from "node:http";
import type { Server as HttpsServer } from "node:https";
import type { Duplex } from "node:stream";
import { WebSocketServer, type WebSocket } from "ws";
import type { AuthContext, TokenService } from "../auth/tokens.js";
import { CLOSE_UNAUTHORIZED, type Connection, type Hub } from "../hub.js";
import { LIMITS_RATE, type RateLimiter } from "../ratelimit/index.js";
import type { UserStore } from "../store/types.js";
import { AppError } from "../util/errors.js";
import { bearerToken } from "./app.js";
import type { TrustFn } from "./proxy.js";
import { isSecureRequest } from "./tls.js";

export interface WsDeps {
  hub: Hub;
  tokens: TokenService;
  users: UserStore;
  limiter: RateLimiter;
  authRequired: boolean;
  /** Client IP of an upgrade request (honours X-Forwarded-For behind a trusted proxy). */
  clientIp: (req: IncomingMessage) => string;
  /** Production: refuse upgrades that didn't come over TLS (wss://, directly or through the trusted proxy). */
  requireTls?: boolean;
  trustProxy?: TrustFn;
  /**
   * Accept the token as `?access_token=` (development only). URLs end up in proxy and server access logs, so in
   * production the token must come in the Authorization header, which the app always uses.
   */
  allowQueryToken?: boolean;
}

/**
 * Serves the chat WebSocket at /ws on [server]. The access token is checked during the HTTP upgrade, before the
 * socket exists, so an unauthenticated client gets a plain 401 and never a socket:
 *
 *   Authorization: Bearer <access token>        (the app)
 *   /ws?access_token=<access token>             (development only: clients that can't set headers, e.g. browsers)
 *
 * The socket is closed with code 4401 when the token expires or the account signs out; the app then refreshes its
 * token and reconnects.
 */
export function attachWebSocket(server: Server | HttpsServer, deps: WsDeps): WebSocketServer {
  const wss = new WebSocketServer({ noServer: true, maxPayload: 16 * 1024 });

  server.on("upgrade", (req: IncomingMessage, socket: Duplex, head: Buffer) => {
    const url = new URL(req.url ?? "/", "http://localhost");
    if (url.pathname !== "/ws") return reject(socket, 404, "Not Found");
    if (deps.requireTls && !isSecureRequest(req, deps.trustProxy ?? (() => false))) return reject(socket, 403, "Forbidden");

    authenticate(req, url, deps)
      .then((auth) => {
        wss.handleUpgrade(req, socket, head, (ws) => onConnection(ws, auth, deps));
      })
      .catch((e) => {
        const status = e instanceof AppError ? e.status : 500;
        if (!(e instanceof AppError)) console.error("ws upgrade failed", e);
        reject(socket, status, status === 401 ? "Unauthorized" : status === 429 ? "Too Many Requests" : "Error");
      });
  });
  return wss;
}

/** Unsent bytes a socket may hold before it counts as a slow consumer. */
const MAX_BUFFERED_BYTES = 1024 * 1024;

type UpgradeAuth =(AuthContext & { displayName: string }) | null;

async function authenticate(req: IncomingMessage, url: URL, deps: WsDeps): Promise<UpgradeAuth> {
  const decision = await deps.limiter.hit(`ws:${deps.clientIp(req)}`, LIMITS_RATE.connectsPerMinute, 60_000);
  if (!decision.allowed) throw new AppError(429, "rate_limited");

  const fromQuery = deps.allowQueryToken ? url.searchParams.get("access_token") : null;
  const token = bearerToken(req.headers.authorization) ?? fromQuery ?? undefined;
  if (!token) {
    if (deps.authRequired) throw new AppError(401, "missing_token");
    return null; // anonymous mode: identity comes from hello
  }
  // checkSession: a device that signed out can't reopen a socket with its still-unexpired access token.
  const auth = await deps.tokens.verifyAccess(token, { checkSession: true });
  const user = await deps.users.findById(auth.userId);
  if (!user) throw new AppError(401, "invalid_token");
  return { ...auth, displayName: user.displayName };
}

function onConnection(ws: WebSocket, auth: UpgradeAuth, deps: WsDeps) {
  const { hub } = deps;
  const conn: Connection = {
    send: (frame) => {
      if (ws.readyState !== ws.OPEN) return;
      // A client that stopped reading (stalled network, frozen app) would otherwise grow this buffer without bound.
      // Dropping it is safe: the app reconnects and its sync fetches whatever it missed.
      if (ws.bufferedAmount > MAX_BUFFERED_BYTES) {
        ws.terminate();
        return;
      }
      ws.send(JSON.stringify(frame));
    },
    close: (code, reason) => ws.close(code, reason),
  };

  let expiry: NodeJS.Timeout | undefined;
  if (auth) {
    hub.attach(conn, auth.userId, auth.sid, auth.displayName);
    // setTimeout caps at ~24.8 days; access tokens live minutes.
    const ms = Math.min(Math.max(0, auth.expiresAt - Date.now()), 2 ** 31 - 1);
    expiry = setTimeout(() => ws.close(CLOSE_UNAUTHORIZED, "token expired"), ms);
  }

  // Frames from one connection are handled in order.
  let queue = Promise.resolve();
  ws.on("message", (data, isBinary) => {
    if (isBinary) return;
    queue = queue.then(() => hub.receive(conn, data.toString())).catch((e) => console.error("frame failed", e));
  });
  const done = () => {
    clearTimeout(expiry);
    hub.disconnected(conn);
  };
  ws.on("close", done);
  ws.on("error", done);
}

function reject(socket: Duplex, status: number, text: string) {
  if (socket.writable) {
    socket.write(`HTTP/1.1 ${status} ${text}\r\nConnection: close\r\nContent-Length: 0\r\n\r\n`);
  }
  socket.destroy();
}
