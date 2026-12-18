/**
 * A terminal chat user for testing the app against a local relay, so one emulator has someone to talk to.
 *
 *   npm run peer -- --room "Hiking Club" --name Alex [--url ws://localhost:8080/ws]
 *
 * Creates the room if it doesn't exist, joins it, prints the recent history and every new message, and sends each
 * line you type. Ctrl+C to quit.
 */
import { randomUUID } from "node:crypto";
import { createInterface } from "node:readline";
import { parseArgs } from "node:util";
import WebSocket from "ws";
import { cleanRoomName, toRoomId } from "../src/protocol.js";

const { values } = parseArgs({
  options: {
    room: { type: "string", default: "Test" },
    name: { type: "string", default: "Peer" },
    url: { type: "string", default: `ws://localhost:${process.env.PORT ?? 8080}/ws` },
  },
});
const roomName = cleanRoomName(values.room!);
const roomId = toRoomId(roomName);
const name = values.name!;
// Stable per name, so restarting the peer keeps "its" messages and membership.
const userId = `peer-${name.toLowerCase()}`;

const ws = new WebSocket(values.url!);
const send = (frame: object) => ws.send(JSON.stringify(frame));
const time = (ms: number) => new Date(ms).toLocaleTimeString();
// Our sent messages waiting for the server's ack, which is when they are printed (with the server's time).
const pending = new Map<string, string>();

ws.on("open", () => {
  console.log(`Connected to ${values.url} as ${name}. Room "${roomName}" (id "${roomId}"). Type to send.`);
  // Hello with no rooms first, so "create" can still tell whether the room is new.
  send({ type: "hello", userId, name, rooms: [], v: 1 });
  send({ type: "create", reqId: "create", roomId, roomName });
  send({ type: "join", roomId, roomName });
  send({ type: "sync", rooms: [{ roomId, since: 0 }] });
});

ws.on("message", (data) => {
  const frame = JSON.parse(data.toString());
  switch (frame.type) {
    case "msg":
      if (frame.roomId === roomId) {
        const who = frame.senderId === userId ? "you" : frame.senderName;
        console.log(`[${time(frame.sentAt)}] ${who}: ${frame.text}`);
      }
      break;
    case "ack": {
      const text = pending.get(frame.id);
      pending.delete(frame.id);
      if (text !== undefined) console.log(`[${time(frame.sentAt)}] you: ${text}`);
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

ws.on("close", () => {
  console.log("Disconnected.");
  process.exit(0);
});
ws.on("error", (e) => {
  console.error(`Can't reach ${values.url}: ${e.message || (e as NodeJS.ErrnoException).code}. Is the relay running (npm run dev)?`);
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
