/**
 * A terminal chat user for testing the app against a local relay, so one emulator has someone to talk to.
 *
 *   npm run peer -- --room "Hiking Club" --name Alex [--server http://localhost:8080] [--password ...]
 *
 * Signs in as peer-<name>@example.test (registering it the first time), opens the WebSocket with the access token,
 * creates/joins the room, prints the recent history and every new message, and sends each line you type.
 * With --anonymous it skips sign-in, for a server running with AUTH_REQUIRED=false. Ctrl+C to quit.
 */
import { randomUUID } from "node:crypto";
import { createInterface } from "node:readline";
import { parseArgs } from "node:util";
import WebSocket from "ws";
import { cleanRoomName, PROTOCOL_VERSION, toRoomId } from "../src/protocol.js";

const { values } = parseArgs({
  options: {
    room: { type: "string", default: "Test" },
    name: { type: "string", default: "Peer" },
    server: { type: "string", default: `http://localhost:${process.env.PORT ?? 8080}` },
    password: { type: "string", default: "peer-password" },
    anonymous: { type: "boolean", default: false },
  },
});
const roomName = cleanRoomName(values.room!);
const roomId = toRoomId(roomName);
const name = values.name!;
const server = values.server!.replace(/\/$/, "");
const wsUrl = server.replace(/^http/, "ws") + "/ws";

/** Logs in, or registers on first use. Returns the access token and this account's user id. */
async function signIn(): Promise<{ token: string; userId: string }> {
  const email = `peer-${name.toLowerCase().replace(/[^a-z0-9]+/g, "-")}@example.test`;
  const deviceId = `peer-${name.toLowerCase().replace(/[^a-z0-9]+/g, "-")}`;
  const post = (path: string, body: object) =>
    fetch(`${server}/v1/auth/${path}`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
    });
  let res = await post("login", { email, password: values.password, deviceId });
  if (res.status === 401) res = await post("register", { email, password: values.password, displayName: name, deviceId });
  if (!res.ok) throw new Error(`sign-in failed: ${res.status} ${await res.text()}`);
  const body = (await res.json()) as { accessToken: string; user: { id: string } };
  return { token: body.accessToken, userId: body.user.id };
}

let auth: { token: string; userId: string };
try {
  auth = values.anonymous ? { token: "", userId: `peer-${name.toLowerCase()}` } : await signIn();
} catch (e) {
  console.error(`Can't sign in at ${server}: ${(e as Error).message}. Is the relay running (npm run dev)?`);
  process.exit(1);
}
const { userId } = auth;

const ws = new WebSocket(wsUrl, auth.token ? { headers: { Authorization: `Bearer ${auth.token}` } } : {});
const send = (frame: object) => ws.send(JSON.stringify(frame));
const time = (ms: number) => new Date(ms).toLocaleTimeString();
// Our sent messages waiting for the server's ack, which is when they are printed (with the server's time).
const pending = new Map<string, string>();

ws.on("open", () => {
  console.log(`Connected to ${wsUrl} as ${name}. Room "${roomName}" (id "${roomId}"). Type to send.`);
  // Hello with no rooms first, so "create" can still tell whether the room is new.
  send({ type: "hello", userId, name, rooms: [], v: PROTOCOL_VERSION });
  send({ type: "create", reqId: "create", roomId, roomName });
  send({ type: "join", roomId, roomName });
  send({ type: "sync", rooms: [{ roomId, sinceSeq: 0 }] });
});

ws.on("message", (data) => {
  const frame = JSON.parse(data.toString());
  switch (frame.type) {
    case "msg":
      if (frame.roomId === roomId) {
        const who = frame.senderId === userId ? "you" : frame.senderName;
        console.log(`[#${frame.seq} ${time(frame.sentAt)}] ${who}: ${frame.text}`);
      }
      break;
    case "ack": {
      const text = pending.get(frame.id);
      pending.delete(frame.id);
      if (text !== undefined) console.log(`[#${frame.seq} ${time(frame.sentAt)}] you: ${text}`);
      break;
    }
    case "create_result":
      console.log(frame.created ? "(room created)" : "(room already existed, joined it)");
      break;
    case "error":
      console.log(`(server error: ${frame.code}${frame.message ? ` - ${frame.message}` : ""})`);
      break;
  }
});

ws.on("close", (code) => {
  console.log(code === 4401 ? "Disconnected: token expired or signed out. Run the peer again." : "Disconnected.");
  process.exit(0);
});
ws.on("unexpected-response", (_req, res) => {
  console.error(`WebSocket refused: HTTP ${res.statusCode}`);
  process.exit(1);
});
ws.on("error", (e) => {
  console.error(`Can't reach ${wsUrl}: ${e.message || (e as NodeJS.ErrnoException).code}. Is the relay running (npm run dev)?`);
  process.exit(1);
});

// Lines typed (or piped) before the socket opens are queued and sent once it does.
const lines: string[] = [];
ws.on("open", () => lines.splice(0).forEach(sendText));
createInterface({ input: process.stdin }).on("line", (line) => {
  if (ws.readyState === WebSocket.OPEN) sendText(line);
  else lines.push(line);
});

function sendText(line: string) {
  const text = line.trim();
  if (!text) return;
  const id = randomUUID();
  pending.set(id, text);
  send({ type: "send", id, roomId, roomName, senderName: name, text, sentAt: Date.now() });
}
