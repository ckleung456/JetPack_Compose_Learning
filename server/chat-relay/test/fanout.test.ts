import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { Hub, type Connection } from "../src/hub.js";
import { MemoryMembers } from "../src/members/index.js";
import type { MsgFrame, ServerFrame } from "../src/protocol.js";
import { parseClientFrame } from "../src/protocol.js";
import type { PushOptions, PushSender } from "../src/push.js";
import { HmsSender, chunk, mapLimit, pushData } from "../src/push.js";
import { MemoryRateLimiter } from "../src/ratelimit/index.js";
import { MemorySeq } from "../src/seq/index.js";
import { SqliteStores } from "../src/store/sqlite.js";
import type { Device } from "../src/store/types.js";

class FakeConn implements Connection {
  frames: ServerFrame[] = [];
  closed?: { code: number; reason: string };
  userId?: string;
  auth?: { sid: string; displayName: string };
  deviceId?: string;
  v?: number;
  focusedRoom?: string | null;
  send(frame: ServerFrame) {
    this.frames.push(frame);
  }
  close(code: number, reason: string) {
    this.closed = { code, reason };
  }
  of<T extends ServerFrame["type"]>(type: T) {
    return this.frames.filter((f) => f.type === type) as Extract<ServerFrame, { type: T }>[];
  }
}

class FakePush implements PushSender {
  sent: { devices: Device[]; message: MsgFrame; silent: boolean }[] = [];
  async send(devices: Device[], message: MsgFrame, options: PushOptions = {}) {
    this.sent.push({ devices, message, silent: !!options.silent });
    return [];
  }
  deviceIds(i: number) {
    return this.sent[i].devices.map((d) => d.deviceId).sort();
  }
}

const hiking = { roomId: "hiking", roomName: "Hiking" };

describe("fan-out", () => {
  let store: SqliteStores;
  let push: PushSender & { sent?: FakePush["sent"] };
  let hub: Hub;
  let clock: number;

  const makeHub = (options: { largeRoomMembers?: number; push?: PushSender } = {}) => {
    push = options.push ?? new FakePush();
    hub = new Hub({
      store,
      devices: store,
      push,
      seq: new MemorySeq((roomId) => store.lastSeq(roomId)),
      limiter: new MemoryRateLimiter(() => clock),
      authRequired: true,
      largeRoomMembers: options.largeRoomMembers,
      pushCoalesceMs: 60_000,
      now: () => clock,
    });
  };
  const fake = () => push as FakePush;

  /** A v3 app: says which install it is. [deviceId] null: an app before v3, which doesn't. */
  const connect = async (userId: string, deviceId: string | null = `${userId}-phone`, rooms = [hiking], v = 3) => {
    const conn = new FakeConn();
    hub.attach(conn, userId, `sid-${userId}-${deviceId}`, userId.toUpperCase());
    await hub.receive(conn, JSON.stringify({ type: "hello", rooms, v, ...(deviceId ? { deviceId } : {}) }));
    return conn;
  };
  const send = (conn: FakeConn, id: string, text = "hi") =>
    hub.receive(conn, JSON.stringify({ type: "send", id, ...hiking, senderName: "x", text, sentAt: 0 }));
  const device = (userId: string, deviceId: string, provider: Device["provider"] = "fcm") =>
    store.upsertDevice({ userId, deviceId, provider, token: `${userId}-${deviceId}` }, "1.0", 0);

  beforeEach(() => {
    store = new SqliteStores(":memory:");
    clock = 1_000;
    makeHub();
  });

  describe("small rooms", () => {
    it("sends a silent push to the unconnected devices of a connected member, skipping JPush", async () => {
      const alice = await connect("alice");
      await connect("bob", "phone");
      await device("bob", "phone");
      await device("bob", "tablet");
      await device("bob", "xiaomi", "jpush");

      await send(alice, "m1");
      await hub.flushPushes();

      expect(fake().sent).toHaveLength(1);
      expect(fake().sent[0].silent).toBe(true);
      expect(fake().deviceIds(0)).toEqual(["tablet"]);
    });

    it("sends a notification push to every device once the member has no connection", async () => {
      const alice = await connect("alice");
      const bob = await connect("bob", "phone");
      await device("bob", "phone");
      await device("bob", "xiaomi", "jpush");
      hub.disconnected(bob);

      await send(alice, "m1");
      await hub.flushPushes();

      expect(fake().sent.map((s) => s.silent)).toEqual([false]);
      expect(fake().deviceIds(0)).toEqual(["phone", "xiaomi"]);
    });

    it("sends no silent push when a connected socket doesn't say which device it is (pre-v3 app)", async () => {
      const alice = await connect("alice");
      // null, not undefined: undefined would take the default device id, and the tablet rightly get a silent push.
      await connect("bob", null, [hiking], 2);
      await device("bob", "tablet");

      await send(alice, "m1");
      await hub.flushPushes();
      expect(fake().sent).toEqual([]);
    });

    it("delivers the message to the sender's other sockets, but not back to the sending one", async () => {
      const phone = await connect("alice", "phone");
      const tablet = await connect("alice", "tablet");

      await send(phone, "m1");

      expect(phone.of("msg")).toEqual([]);
      expect(phone.of("ack")).toHaveLength(1);
      expect(tablet.of("msg").map((m) => m.id)).toEqual(["m1"]);
    });

    it("doesn't make the sender wait for push services", async () => {
      makeHub({ push: { send: () => new Promise<string[]>(() => {}) } }); // a push service that never answers
      const alice = await connect("alice");
      const bob = await connect("bob");
      await device("bob", "phone");
      hub.disconnected(bob);

      await send(alice, "m1");
      await send(alice, "m2");
      expect(alice.of("ack").map((a) => a.id)).toEqual(["m1", "m2"]);
    });
  });

  describe("large rooms", () => {
    beforeEach(() => makeHub({ largeRoomMembers: 2 }));

    it("hints v3 sockets that aren't showing the room, and sends full messages otherwise", async () => {
      const alice = await connect("alice");
      const bob = await connect("bob");
      const carol = await connect("carol");
      await hub.receive(carol, JSON.stringify({ type: "focus", roomId: "hiking" }));
      const dave = await connect("dave", null, [hiking], 2);

      await send(alice, "m1");

      expect(bob.of("msg")).toEqual([]);
      expect(bob.of("room_hint")).toEqual([{ type: "room_hint", roomId: "hiking", seq: 1 }]);
      expect(carol.of("msg").map((m) => m.id)).toEqual(["m1"]);
      expect(dave.of("msg").map((m) => m.id)).toEqual(["m1"]);

      await hub.receive(carol, JSON.stringify({ type: "focus", roomId: null }));
      await send(alice, "m2");
      expect(carol.of("room_hint").map((h) => h.seq)).toEqual([2]);
    });

    it("sends no silent pushes (devices catch up when opened)", async () => {
      const alice = await connect("alice");
      await connect("bob");
      await connect("carol");
      await device("bob", "tablet");

      await send(alice, "m1");
      await hub.flushPushes();
      expect(fake().sent).toEqual([]);
    });

    it("coalesces notifications to one per room per window", async () => {
      const alice = await connect("alice");
      for (const user of ["bob", "carol"]) {
        hub.disconnected(await connect(user));
        await device(user, "phone");
      }

      for (let i = 0; i < 5; i++) await send(alice, `m${i}`);
      await hub.flushPushes();
      expect(fake().sent).toHaveLength(1);
      expect(fake().sent[0].devices.map((d) => d.userId).sort()).toEqual(["bob", "carol"]);

      clock += 60_001;
      await send(alice, "m5");
      await hub.flushPushes();
      expect(fake().sent.map((s) => s.message.id)).toEqual(["m0", "m5"]);
    });
  });

  describe("sync and history", () => {
    /** Stores [count] messages in hiking directly (faster than sending, and no rate limit). */
    const seed = async (count: number) => {
      await store.ensureRoom(hiking, 0);
      for (let seq = 1; seq <= count; seq++) {
        await store.insertMessage({
          type: "msg", id: `m${seq}`, ...hiking, senderId: "alice", senderName: "A", text: "t", sentAt: seq, seq,
        });
      }
    };
    const sync = (conn: FakeConn, sinceSeq: number) =>
      hub.receive(conn, JSON.stringify({ type: "sync", rooms: [{ roomId: "hiking", sinceSeq }] }));

    it("returns the newest page and marks the gap when more was missed", async () => {
      await seed(250);
      const bob = await connect("bob");
      await sync(bob, 0);

      const seqs = bob.of("msg").map((m) => m.seq);
      expect(seqs).toHaveLength(200);
      expect([seqs[0], seqs.at(-1)]).toEqual([51, 250]);
      expect(bob.of("sync_done")).toEqual([{ type: "sync_done", roomId: "hiking", upToSeq: 250, truncated: true, oldestSeq: 51 }]);
    });

    it("moves the cursor even when nothing is new, and only for v3 apps", async () => {
      await seed(3);
      const bob = await connect("bob");
      await sync(bob, 3);
      expect(bob.of("msg")).toEqual([]);
      expect(bob.of("sync_done")).toEqual([{ type: "sync_done", roomId: "hiking", upToSeq: 3, truncated: false }]);

      const old = await connect("carol", null, [hiking], 2);
      await sync(old, 0);
      expect(old.of("msg")).toHaveLength(3);
      expect(old.of("sync_done")).toEqual([]);
    });

    it("loads history before a seq, oldest first, saying whether there is more", async () => {
      await seed(250);
      const bob = await connect("bob");
      await hub.receive(bob, JSON.stringify({ type: "history", reqId: "h1", roomId: "hiking", beforeSeq: 51, limit: 20 }));
      await hub.receive(bob, JSON.stringify({ type: "history", reqId: "h2", roomId: "hiking", beforeSeq: 31 }));

      const [first, second] = bob.of("history_result");
      expect(first.messages.map((m) => m.seq)).toEqual(Array.from({ length: 20 }, (_, i) => 31 + i));
      expect(first.hasMore).toBe(true);
      expect(second.messages.map((m) => m.seq)).toEqual(Array.from({ length: 30 }, (_, i) => 1 + i));
      expect(second.hasMore).toBe(false);
    });

    it("answers history for rooms the user isn't in with nothing", async () => {
      await seed(5);
      const mallory = await connect("mallory", "x", []);
      await hub.receive(mallory, JSON.stringify({ type: "history", reqId: "h1", roomId: "hiking", beforeSeq: 6 }));
      expect(mallory.of("history_result")[0]).toMatchObject({ messages: [], hasMore: false });
    });
  });

  describe("membership cache", () => {
    it("follows join, leave and a hello that drops a room", async () => {
      const alice = await connect("alice");
      const bob = await connect("bob");
      await send(alice, "m1"); // loads the cache with alice and bob

      const bob2 = await connect("bob", "tablet", []); // bob's app no longer lists the room
      await send(alice, "m2");
      expect(bob2.of("msg")).toEqual([]);
      expect(bob.of("msg").map((m) => m.id)).toEqual(["m1"]);

      await hub.receive(bob2, JSON.stringify({ type: "join", ...hiking }));
      await send(alice, "m3");
      expect(bob2.of("msg").map((m) => m.id)).toEqual(["m3"]);

      await hub.receive(bob2, JSON.stringify({ type: "leave", roomId: "hiking" }));
      await send(alice, "m4");
      expect(bob2.of("msg").map((m) => m.id)).toEqual(["m3"]);
    });

    it("doesn't cache a load that raced with a write", async () => {
      let release!: (members: string[]) => void;
      const cache = new MemoryMembers(() => new Promise((resolve) => (release = resolve)));
      const loading = cache.members("hiking");
      await cache.added("bob", ["hiking"]); // lands while the stale load is in flight
      release(["alice"]);
      expect(await loading).toEqual(["alice"]);

      // Not cached, so the next read loads again.
      const again = cache.members("hiking");
      release(["alice", "bob"]);
      expect(await again).toEqual(["alice", "bob"]);
    });
  });
});

describe("push helpers", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("chunks lists and bounds concurrency", async () => {
    expect(chunk([1, 2, 3, 4, 5], 2)).toEqual([[1, 2], [3, 4], [5]]);
    let inFlight = 0;
    let peak = 0;
    const results = await mapLimit([1, 2, 3, 4, 5, 6], 2, async (n) => {
      peak = Math.max(peak, ++inFlight);
      await new Promise((r) => setTimeout(r, 1));
      inFlight--;
      return n * 10;
    });
    expect(results).toEqual([10, 20, 30, 40, 50, 60]);
    expect(peak).toBe(2);
  });

  it("marks silent pushes in the payload", () => {
    const m: MsgFrame = { type: "msg", id: "m1", roomId: "r", roomName: "R", senderId: "a", senderName: "A", text: "t", sentAt: 1, seq: 1 };
    expect(pushData(m)).not.toHaveProperty("silent");
    expect(pushData(m, 1000, true).silent).toBe("1");
  });

  it("splits HMS sends into requests of at most 1000 tokens and collects every batch's invalid tokens", async () => {
    const sends: string[][] = [];
    vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
      if (url.includes("oauth")) return new Response(JSON.stringify({ access_token: "t", expires_in: 3600 }));
      const tokens = JSON.parse(init.body as string).message.token as string[];
      sends.push(tokens);
      return new Response(JSON.stringify({ code: "80100000", msg: JSON.stringify({ illegal_tokens: [tokens[0]] }) }));
    });
    const devices = Array.from({ length: 2500 }, (_, i): Device => ({ userId: "u", deviceId: `d${i}`, provider: "hms", token: `t${i}` }));
    const m: MsgFrame = { type: "msg", id: "m1", roomId: "r", roomName: "R", senderId: "a", senderName: "A", text: "t", sentAt: 1, seq: 1 };

    const invalid = await new HmsSender("app", "secret").send(devices, m);

    expect(sends.map((s) => s.length)).toEqual([1000, 1000, 500]);
    expect(invalid.sort()).toEqual(["t0", "t1000", "t2000"]);
  });
});

describe("protocol v3 frames", () => {
  it("parses hello.deviceId, history and focus", () => {
    expect(parseClientFrame(JSON.stringify({ type: "hello", rooms: [], v: 3, deviceId: "dev-1" }))).not.toBeNull();
    expect(parseClientFrame(JSON.stringify({ type: "history", reqId: "r", roomId: "hiking", beforeSeq: 10 }))).not.toBeNull();
    expect(parseClientFrame(JSON.stringify({ type: "history", reqId: "r", roomId: "hiking", beforeSeq: "10" }))).toBeNull();
    expect(parseClientFrame(JSON.stringify({ type: "focus", roomId: "hiking" }))).toEqual({ type: "focus", roomId: "hiking" });
    expect(parseClientFrame(JSON.stringify({ type: "focus" }))).toEqual({ type: "focus", roomId: null });
  });
});
