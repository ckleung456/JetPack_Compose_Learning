import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { DatabaseSync } from "node:sqlite";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import WebSocket from "ws";
import { loadConfig } from "../src/config.js";
import { createRelay, type Relay } from "../src/server.js";
import { SqliteStores } from "../src/store/sqlite.js";

describe("WebSocket over a real port", () => {
  let relay: Relay;
  let base: string;

  beforeEach(async () => {
    relay = await createRelay({ ...loadConfig({}), dbPath: ":memory:", scryptCost: 1 << 10 }, { push: { send: async () => [] } });
    await relay.app.listen({ port: 0, host: "127.0.0.1" });
    const { port } = relay.app.server.address() as { port: number };
    base = `127.0.0.1:${port}`;
  });
  afterEach(async () => {
    await relay.close();
  });

  const register = async (email: string, displayName: string) =>
    (
      await relay.app.inject({
        method: "POST",
        url: "/v1/auth/register",
        payload: { email, password: "long enough", displayName, deviceId: "d1" },
      })
    ).json();

  /** Opens a socket; resolves with it and its received frames, or rejects with the upgrade's HTTP status. */
  const open = (token?: string) =>
    new Promise<{ ws: WebSocket; frames: any[]; closed: Promise<number> }>((resolve, reject) => {
      const ws = new WebSocket(`ws://${base}/ws`, token ? { headers: { Authorization: `Bearer ${token}` } } : {});
      const frames: any[] = [];
      const closed = new Promise<number>((r) => ws.on("close", (code) => r(code)));
      ws.on("message", (d) => frames.push(JSON.parse(d.toString())));
      ws.on("open", () => resolve({ ws, frames, closed }));
      ws.on("unexpected-response", (_req, res) => reject(res.statusCode));
      ws.on("error", () => {});
    });
  const until = async (cond: () => boolean) => {
    for (let i = 0; i < 100 && !cond(); i++) await new Promise((r) => setTimeout(r, 10));
    expect(cond()).toBe(true);
  };

  it("rejects an upgrade without a valid token with HTTP 401", async () => {
    await expect(open()).rejects.toBe(401);
    await expect(open("mock.bogus.unsigned")).rejects.toBe(401);
  });

  it("relays between two signed-in users, with names from their accounts", async () => {
    const alice = await register("alice@example.com", "Alice");
    const bob = await register("bob@example.com", "Bob");
    const a = await open(alice.accessToken);
    const b = await open(bob.accessToken);
    const room = { roomId: "hiking", roomName: "Hiking" };
    a.ws.send(JSON.stringify({ type: "hello", rooms: [room], v: 2 }));
    b.ws.send(JSON.stringify({ type: "hello", rooms: [room], v: 2 }));
    await new Promise((r) => setTimeout(r, 50));
    a.ws.send(JSON.stringify({ type: "send", id: "m1", ...room, senderName: "whoever", text: "hi", sentAt: 0 }));

    await until(() => b.frames.some((f) => f.type === "msg"));
    expect(b.frames.find((f) => f.type === "msg")).toMatchObject({ senderId: alice.user.id, senderName: "Alice", seq: 1 });
    expect(a.frames.find((f) => f.type === "ack")).toMatchObject({ id: "m1", seq: 1 });
    a.ws.close();
    b.ws.close();
  });

  it("closes sockets with 4401 on sign-out-everywhere, and refuses to reopen with the old token", async () => {
    const alice = await register("alice@example.com", "Alice");
    const a = await open(alice.accessToken);
    await relay.app.inject({
      method: "POST",
      url: "/v1/auth/logout-all",
      payload: {},
      headers: { authorization: `Bearer ${alice.accessToken}` },
    });
    expect(await a.closed).toBe(4401);
    await expect(open(alice.accessToken)).rejects.toBe(401);
  });
});

describe("SQLite upgrade from a version 1 file", () => {
  it("numbers existing messages and keeps push tokens as legacy devices", async () => {
    const dir = mkdtempSync(join(tmpdir(), "relay-"));
    const path = join(dir, "chat.db");
    const v1 = new DatabaseSync(path);
    v1.exec(`
      CREATE TABLE rooms (room_id TEXT PRIMARY KEY, room_name TEXT NOT NULL, created_at INTEGER NOT NULL);
      CREATE TABLE members (user_id TEXT NOT NULL, room_id TEXT NOT NULL, PRIMARY KEY (user_id, room_id));
      CREATE TABLE messages (id TEXT PRIMARY KEY, room_id TEXT NOT NULL, sender_id TEXT NOT NULL, sender_name TEXT NOT NULL,
        text TEXT NOT NULL, sent_at INTEGER NOT NULL);
      CREATE TABLE devices (user_id TEXT PRIMARY KEY, provider TEXT NOT NULL, token TEXT NOT NULL, updated_at INTEGER NOT NULL);
      INSERT INTO rooms VALUES ('hiking', 'Hiking', 1);
      INSERT INTO messages VALUES ('b', 'hiking', 'u', 'U', 'second', 20), ('a', 'hiking', 'u', 'U', 'first', 10);
      INSERT INTO devices VALUES ('u', 'fcm', 'tok', 1);
    `);
    v1.close();

    const store = new SqliteStores(path);
    try {
      expect((await store.messagesSince("hiking", { sinceSeq: 0 })).map((m) => [m.id, m.seq])).toEqual([["a", 1], ["b", 2]]);
      expect(await store.lastSeq("hiking")).toBe(2);
      expect(await store.forUsers(["u"])).toEqual([{ userId: "u", deviceId: "legacy", provider: "fcm", token: "tok" }]);
    } finally {
      await store.close();
      rmSync(dir, { recursive: true, force: true });
    }
  });
});
