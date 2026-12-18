import { mkdirSync } from "node:fs";
import { createServer } from "node:http";
import { dirname } from "node:path";
import { WebSocketServer, type WebSocket } from "ws";
import { Hub, type Connection } from "./hub.js";
import { FcmSender, HmsSender, JPushSender, RoutingPushSender, type PushSender } from "./push.js";
import { Store } from "./store.js";

const port = Number(process.env.PORT ?? 8080);
const dbPath = process.env.DB_PATH ?? "./data/chat.db";
if (dbPath !== ":memory:") mkdirSync(dirname(dbPath), { recursive: true });

const senders: Record<string, PushSender> = {};
if (process.env.GOOGLE_APPLICATION_CREDENTIALS) senders.fcm = new FcmSender();
if (process.env.HMS_APP_ID && process.env.HMS_CLIENT_SECRET) {
  senders.hms = new HmsSender(process.env.HMS_APP_ID, process.env.HMS_CLIENT_SECRET);
}
if (process.env.JPUSH_APP_KEY && process.env.JPUSH_MASTER_SECRET) {
  senders.jpush = new JPushSender({
    appKey: process.env.JPUSH_APP_KEY,
    masterSecret: process.env.JPUSH_MASTER_SECRET,
    androidPackage: process.env.ANDROID_PACKAGE || "com.example.myapplication",
    xiaomiChannelId: process.env.JPUSH_XIAOMI_CHANNEL_ID || undefined,
    oppoChannelId: process.env.JPUSH_OPPO_CHANNEL_ID || undefined,
  });
}
console.log(`Push: ${Object.keys(senders).join(", ") || "disabled"}`);

const store = new Store(dbPath);
const hub = new Hub(store, new RoutingPushSender(senders));

const server = createServer((req, res) => {
  if (req.url === "/healthz") {
    res.writeHead(200, { "Content-Type": "text/plain" }).end("ok");
  } else {
    res.writeHead(404).end();
  }
});

const wss = new WebSocketServer({ server, path: "/ws", maxPayload: 16 * 1024 });

wss.on("connection", (ws: WebSocket) => {
  const conn: Connection = {
    send: (frame) => {
      if (ws.readyState === ws.OPEN) ws.send(JSON.stringify(frame));
    },
    close: (code, reason) => ws.close(code, reason),
  };
  // Frames from one connection are handled in order.
  let queue = Promise.resolve();
  ws.on("message", (data, isBinary) => {
    if (isBinary) return;
    queue = queue.then(() => hub.receive(conn, data.toString())).catch((e) => console.error("frame failed", e));
  });
  ws.on("close", () => hub.disconnected(conn));
  ws.on("error", () => hub.disconnected(conn));
});

server.listen(port, () => console.log(`chat-relay listening on :${port} (ws path /ws)`));

const shutdown = () => {
  wss.close();
  server.close(() => {
    store.close();
    process.exit(0);
  });
};
process.on("SIGTERM", shutdown);
process.on("SIGINT", shutdown);
