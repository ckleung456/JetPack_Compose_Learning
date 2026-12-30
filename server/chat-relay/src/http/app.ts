import Fastify, { type FastifyInstance, type FastifyReply, type FastifyRequest } from "fastify";
import type { IdempotencyStore } from "../auth/idempotency.js";
import type { PasswordHasher } from "../auth/password.js";
import type { AuthContext, TokenService } from "../auth/tokens.js";
import type { Hub } from "../hub.js";
import { LIMITS_RATE, type RateLimiter } from "../ratelimit/index.js";
import type { Stores } from "../store/types.js";
import { AppError, unauthorized } from "../util/errors.js";
import type { Metrics } from "../infra/metrics.js";
import { METRICS_CONTENT_TYPE, scrape } from "./metrics.js";
import { hstsHeader, isSecureRequest, type Transport } from "./tls.js";
import { authRoutes } from "./routes/auth.js";
import { deviceRoutes } from "./routes/devices.js";
import { meRoutes } from "./routes/me.js";
import { roomRoutes } from "./routes/rooms.js";

declare module "fastify" {
  interface FastifyRequest {
    /** Set by [requireAuth]. */
    auth: AuthContext | null;
  }
}

export interface AppDeps {
  stores: Stores;
  tokens: TokenService;
  passwords: PasswordHasher;
  limiter: RateLimiter;
  /** Recent Idempotency-Key values (register). */
  idempotency: IdempotencyStore;
  hub: Hub;
  /** Extra readiness checks (e.g. Redis ping), run by /readyz. */
  readiness?: () => Promise<void>;
  /** Startup summary shown by /healthz, e.g. { db: "sqlite", redis: "memory", jwt: "mock" }. */
  modes?: Record<string, string>;
  /**
   * GET /metrics on this port, wanting [token] when set. Left out when they are served on a port of their own, or in
   * production without a token (see Config.metricsPort).
   */
  metrics?: { registry: Metrics; token?: string };
  /** TLS served by this process, and whether plain requests are refused (production). Plain HTTP when left out. */
  transport?: Transport;
  now?: () => number;
  logger?: boolean;
}

/** The bearer token of a request, from `Authorization: Bearer <token>`. */
export function bearerToken(header: string | undefined): string | undefined {
  const match = /^Bearer\s+(\S+)$/i.exec(header ?? "");
  return match?.[1];
}

/** Applies a rate limit; over it, fails with 429 and a Retry-After header (seconds). */
export async function enforceLimit(limiter: RateLimiter, key: string, limit: number, windowMs: number): Promise<void> {
  const decision = await limiter.hit(key, limit, windowMs);
  if (!decision.allowed) throw tooManyRequests(decision.retryAfterMs);
}

function tooManyRequests(retryAfterMs: number): AppError {
  return new AppError(429, "rate_limited", "too many requests", {
    "Retry-After": String(Math.max(1, Math.ceil(retryAfterMs / 1000))),
  });
}

/**
 * Checks [password] against [user] (or does the same work against a dummy hash when there is no such user), counting
 * wrong passwords per account: after LIMITS_RATE.passwordFailuresPerAccount of them in the window, even the right
 * password gets 429 until the oldest failure ages out. Keyed by the email, so guessing from many IPs doesn't help and
 * an unknown email behaves exactly like a known one. Used by login, password change and account deletion.
 */
export async function checkPassword(
  deps: Pick<AppDeps, "limiter" | "passwords">,
  emailLower: string,
  password: string,
  user: { passwordHash: string } | undefined
): Promise<boolean> {
  const key = `pw-fail:${emailLower}`;
  const { passwordFailuresPerAccount: limit, passwordFailureWindowMs: windowMs } = LIMITS_RATE;
  const state = await deps.limiter.peek(key, limit, windowMs);
  if (!state.allowed) throw tooManyRequests(state.retryAfterMs);
  const ok = user ? await deps.passwords.verify(password, user.passwordHash) : await deps.passwords.verifyDummy(password);
  if (!ok) await deps.limiter.hit(key, limit, windowMs);
  return ok;
}

/**
 * The REST API (`/v1/...`) and health checks. The WebSocket shares the same HTTP server (see ws.ts); it is not a
 * Fastify route, so that the upgrade can be authenticated before the socket is accepted.
 */
export async function buildApp(deps: AppDeps): Promise<FastifyInstance> {
  const transport = deps.transport;
  // With TLS files, Fastify serves HTTPS (and so the WebSocket, which shares its server, is wss://).
  const app = Fastify({
    logger: deps.logger ?? false,
    // The same trust rule as the WebSocket's client IP and the TLS check (see proxy.ts).
    trustProxy: transport?.trustProxy ?? false,
    bodyLimit: 16 * 1024,
    ...(transport?.tls ? { https: transport.tls } : {}),
  }) as unknown as FastifyInstance;

  app.decorateRequest("auth", null);

  // One error shape for everything: { error: { code, message } }.
  app.setErrorHandler((error: Error & { validation?: unknown; statusCode?: number }, request, reply) => {
    if (error instanceof AppError) {
      return reply.code(error.status).headers(error.headers).send({ error: { code: error.code, message: error.message } });
    }
    if (error.validation) {
      return reply.code(400).send({ error: { code: "bad_request", message: error.message } });
    }
    if (error.statusCode && error.statusCode < 500) {
      return reply.code(error.statusCode).send({ error: { code: "bad_request", message: error.message } });
    }
    request.log.error(error);
    return reply.code(500).send({ error: { code: "internal", message: "internal error" } });
  });
  app.setNotFoundHandler((_request, reply) => reply.code(404).send({ error: { code: "not_found", message: "not found" } }));

  const isHealthCheck = (url: string) => url === "/healthz" || url === "/readyz";
  const hsts = hstsHeader(transport?.hstsMaxAgeS ?? 0);
  // In production, only requests that came over TLS (directly, or through the trusted proxy). Health checks are
  // exempt: load balancers often probe over plain HTTP inside the network.
  app.addHook("onRequest", async (request, reply) => {
    const secure = isSecureRequest(request.raw, transport?.trustProxy ?? (() => false));
    if (secure && hsts) reply.header("strict-transport-security", hsts);
    if (transport?.requireTls && !secure && !isHealthCheck(request.url)) {
      throw new AppError(403, "https_required", "use https");
    }
  });

  // Every request counts against its IP, except the health checks a load balancer polls and the metrics scrapes (the
  // limit lives in Redis, and metrics must stay readable while Redis is down).
  app.addHook("onRequest", async (request) => {
    if (request.url === "/healthz" || request.url === "/readyz" || (deps.metrics && request.url === "/metrics")) return;
    await enforceLimit(deps.limiter, `ip:${request.ip}`, LIMITS_RATE.ipPerMinute, 60_000);
  });

  app.get("/healthz", async (_request, reply) => reply.type("text/plain").send("ok"));
  if (deps.metrics) {
    const { registry, token } = deps.metrics;
    app.get("/metrics", async (request, reply) => {
      const { status, body } = scrape(registry, token, request.headers.authorization);
      return reply.code(status).type(status === 200 ? METRICS_CONTENT_TYPE : "text/plain").send(body);
    });
  }
  app.get("/readyz", async () => {
    await deps.stores.ping();
    await deps.readiness?.();
    return { ok: true, ...deps.modes };
  });

  // Every authenticated route also requires the token's session to still exist, as the WebSocket upgrade does. So an
  // access token stops working the moment its device signs out (or is signed out by a password change), instead of
  // when it expires. One Redis call per request, or a map lookup without Redis.
  const requireAuth: RequireAuth = async (request) => {
    const token = bearerToken(request.headers.authorization);
    if (!token) throw unauthorized("missing_token");
    request.auth = await deps.tokens.verifyAccess(token, { checkSession: true });
  };

  await app.register(authRoutes(deps, requireAuth), { prefix: "/v1/auth" });
  await app.register(meRoutes(deps, requireAuth), { prefix: "/v1/me" });
  await app.register(deviceRoutes(deps, requireAuth), { prefix: "/v1/devices" });
  await app.register(roomRoutes(deps, requireAuth), { prefix: "/v1/rooms" });
  return app;
}

export type RequireAuth = (request: FastifyRequest, reply: FastifyReply) => Promise<void>;
