import { beforeEach, describe, expect, it } from "vitest";
import { CLOSE_UNAUTHORIZED, Hub, type Connection } from "../src/hub.js";
import type { MsgFrame, ServerFrame } from "../src/protocol.js";
import { parseClientFrame } from "../src/protocol.js";
import type { PushSender } from "../src/push.js";
import { JPushSender, openRoomIntent, pushData } from "../src/push.js";
import { MemoryRateLimiter } from "../src/ratelimit/index.js";
import { MemorySeq } from "../src/seq/index.js";
import { SqliteStores } from "../src/store/sqlite.js";
import type { Device } from "../src/store/types.js";

class FakeConn implements Connection {
  frames: ServerFrame[] = [];
  closed?: { code: number; reason: string };
  userId?: string;
  auth?: { sid: string; displayName: string };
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
  sent: { devices: Device[]; message: MsgFrame }[] = [];
  invalid: string[] = [];
  async send(devices: Device[], message: MsgFrame) {
    this.sent.push({ devices, message });
    return this.invalid;
  }
}

const hiking = { roomId: "hiking", roomName: "Hiking" };

describe("Hub (authenticated)", () => {
  let store: SqliteStores;
  let push: FakePush;
  let seq: MemorySeq;
  let hub: Hub;
  let clock: number;

  /** A socket opened with an access token for [userId], then hello with its rooms. */
  const connect = async (userId: string, rooms = [hiking], name = userId.toUpperCase()) => {
    const conn = new FakeConn();
    hub.attach(conn, userId, `sid-${userId}`, name);
    await hub.receive(conn, JSON.stringify({ type: "hello", rooms, v: 2 }));
    return conn;
  };
  const send = (conn: FakeConn, id: string, text = "hi", room = hiking) =>
    hub.receive(conn, JSON.stringify({ type: "send", id, ...room, senderName: "spoofed", text, sentAt: 0 }));

  beforeEach(() => {
    store = new SqliteStores(":memory:");
    push = new FakePush();
    clock = 1_000;
    seq = new MemorySeq((roomId) => store.lastSeq(roomId));
    hub = new Hub({
      store,
      devices: store,
      push,
      seq,
      limiter: new MemoryRateLimiter(() => clock),
      authRequired: true,
      now: () => clock,
    });
  });

  it("acks the sender with a seq and relays to other online members under the account's name", async () => {
    const alice = await connect("alice");
    const bob = await connect("bob");

    await send(alice, "m1");
    await hub.flushPushes();

    expect(alice.of("ack")).toEqual([{ type: "ack", id: "m1", sentAt: 1_000, seq: 1 }]);
    expect(alice.of("msg")).toEqual([]);
    expect(bob.of("msg")[0]).toMatchObject({ id: "m1", senderId: "alice", senderName: "ALICE", roomName: "Hiking", seq: 1 });
    expect(push.sent).toEqual([]);
  });

  it("numbers messages per room, strictly increasing", async () => {
    const alice = await connect("alice", [hiking, { roomId: "books", roomName: "Books" }]);
    await send(alice, "m1");
    await send(alice, "m2");
    await send(alice, "b1", "hi", { roomId: "books", roomName: "Books" });
    await send(alice, "m3");
    expect(alice.of("ack").map((a) => [a.id, a.seq])).toEqual([["m1", 1], ["m2", 2], ["b1", 1], ["m3", 3]]);
  });

  it("reseeds from the database when the counter is lost, never reusing a number", async () => {
    const alice = await connect("alice");
    await send(alice, "m1");
    await send(alice, "m2");
    seq.forget(); // like a Redis flush
    await send(alice, "m3");
    expect(alice.of("ack").map((a) => a.seq)).toEqual([1, 2, 3]);
  });

  it("recovers when the counter is behind the database (seq conflict)", async () => {
    const alice = await connect("alice");
    await send(alice, "m1");
    await send(alice, "m2");
    // A counter that went backwards, e.g. Redis restored from an old snapshot.
    await seq.reseed("hiking", 0);
    (seq as any).counters.set("hiking", 0);
    await send(alice, "m3");
    expect(alice.of("ack").at(-1)).toMatchObject({ id: "m3", seq: 3 });
  });

  it("pushes to every device of members without a connection, and forgets invalid tokens", async () => {
    const alice = await connect("alice");
    const bob = await connect("bob");
    await store.upsertDevice({ userId: "bob", deviceId: "phone", provider: "fcm", token: "bob-phone" }, "1.0", 0);
    await store.upsertDevice({ userId: "bob", deviceId: "tablet", provider: "hms", token: "bob-tablet" }, "1.0", 0);
    hub.disconnected(bob); // app went to the background

    push.invalid = ["bob-tablet"];
    await send(alice, "m1");
    await hub.flushPushes();

    expect(push.sent[0].devices.map((d) => d.deviceId).sort()).toEqual(["phone", "tablet"]);
    expect(push.sent[0].message.seq).toBe(1);
    expect((await store.forUsers(["bob"])).map((d) => d.deviceId)).toEqual(["phone"]);
  });

  it("keeps register_push over the socket working as a 'legacy' device", async () => {
    const bob = await connect("bob");
    await hub.receive(bob, JSON.stringify({ type: "register_push", provider: "hms", token: "bob-token" }));
    expect(await store.forUsers(["bob"])).toEqual([{ userId: "bob", deviceId: "legacy", provider: "hms", token: "bob-token" }]);
  });

  it("does not duplicate a resent message, and re-acks it with the same seq", async () => {
    const alice = await connect("alice");
    await send(alice, "m1");
    clock = 5_000;
    await send(alice, "m1");

    expect(alice.of("ack").map((a) => [a.sentAt, a.seq])).toEqual([[1_000, 1], [1_000, 1]]);
    expect(await store.messagesSince("hiking", { sinceSeq: 0 })).toHaveLength(1);
  });

  it("syncs by seq (v2) and by time (v1), only for the user's rooms", async () => {
    const alice = await connect("alice");
    await send(alice, "m1");
    clock = 2_000;
    await send(alice, "m2");

    const bob = await connect("bob");
    await hub.receive(bob, JSON.stringify({ type: "sync", rooms: [{ roomId: "hiking", sinceSeq: 1 }] }));
    await hub.receive(bob, JSON.stringify({ type: "sync", rooms: [{ roomId: "hiking", since: 0 }] }));
    expect(bob.of("msg").map((m) => m.id)).toEqual(["m2", "m1", "m2"]);
    // The Android client encodes unset fields as null.
    await hub.receive(bob, JSON.stringify({ type: "sync", rooms: [{ roomId: "hiking", sinceSeq: null, since: 1_000 }] }));
    await hub.receive(bob, JSON.stringify({ type: "sync", rooms: [{ roomId: "hiking", sinceSeq: 1, since: null }] }));
    expect(bob.of("msg").map((m) => m.id)).toEqual(["m2", "m1", "m2", "m2", "m2"]);

    const carol = await connect("carol", []);
    await hub.receive(carol, JSON.stringify({ type: "sync", rooms: [{ roomId: "hiking", sinceSeq: 0 }] }));
    expect(carol.of("msg")).toEqual([]);
  });

  it("rate-limits sends per user without closing the socket", async () => {
    const alice = await connect("alice");
    for (let i = 0; i < 21; i++) await send(alice, `m${i}`);
    const errors = alice.of("error");
    expect(errors).toHaveLength(1);
    expect(errors[0]).toMatchObject({ code: "rate_limited", id: "m20" });
    expect(errors[0].retryAfterMs).toBeGreaterThan(0);
    expect(alice.closed).toBeUndefined();
    expect(alice.of("ack")).toHaveLength(20);
  });

  it("ignores hello.userId on an authenticated socket", async () => {
    const conn = new FakeConn();
    hub.attach(conn, "alice", "sid-a", "Alice");
    await hub.receive(conn, JSON.stringify({ type: "hello", userId: "mallory", name: "M", rooms: [hiking] }));
    expect(conn.userId).toBe("alice");
    expect(await store.members("hiking")).toEqual(["alice"]);
  });

  it("closes unauthenticated sockets when auth is required", async () => {
    const conn = new FakeConn();
    await hub.receive(conn, JSON.stringify({ type: "hello", userId: "alice", rooms: [] }));
    expect(conn.closed?.code).toBe(CLOSE_UNAUTHORIZED);
  });

  it("uses a renamed user's new name for later messages", async () => {
    const alice = await connect("alice");
    const bob = await connect("bob");
    hub.renameUser("alice", "Ally");
    await send(alice, "m1");
    expect(bob.of("msg")[0].senderName).toBe("Ally");
  });

  it("closes only the signed-out session's sockets, or all of them", async () => {
    const phone = new FakeConn();
    const tablet = new FakeConn();
    hub.attach(phone, "alice", "s1", "A");
    hub.attach(tablet, "alice", "s2", "A");
    hub.closeUser("alice", "s1");
    expect(phone.closed?.code).toBe(CLOSE_UNAUTHORIZED);
    expect(tablet.closed).toBeUndefined();
    hub.closeUser("alice");
    expect(tablet.closed?.code).toBe(CLOSE_UNAUTHORIZED);
  });

  it("reports whether a created room already existed", async () => {
    const alice = await connect("alice", []);
    const bob = await connect("bob", []);
    await hub.receive(alice, JSON.stringify({ type: "create", reqId: "r1", roomId: "book club", roomName: "Book Club" }));
    await hub.receive(bob, JSON.stringify({ type: "create", reqId: "r2", roomId: "book club", roomName: "BOOK club" }));

    expect(alice.of("create_result")).toEqual([
      { type: "create_result", reqId: "r1", created: true, room: { roomId: "book club", roomName: "Book Club" } },
    ]);
    // Someone else's room: "taken", so the app offers to join it.
    expect(bob.of("create_result")).toEqual([
      { type: "create_result", reqId: "r2", created: false, room: { roomId: "book club", roomName: "Book Club" } },
    ]);
  });

  it("answers a retried create of the user's own room as created, so it isn't offered as someone else's", async () => {
    const alice = await connect("alice", []);
    const create = { type: "create", roomId: "book club", roomName: "Book Club" };
    await hub.receive(alice, JSON.stringify({ ...create, reqId: "r1" })); // its reply was lost
    await hub.receive(alice, JSON.stringify({ ...create, reqId: "r2" }));

    expect(alice.of("create_result").map((r) => r.created)).toEqual([true, true]);
    expect(await store.chat.roomCreatedBy("book club")).toBe("alice");
  });

  it("searches room names, exact match first, treating wildcards literally", async () => {
    const alice = await connect("alice", [hiking, { roomId: "hik", roomName: "Hik" }, { roomId: "100%", roomName: "100%" }]);
    await hub.receive(alice, JSON.stringify({ type: "search", reqId: "r1", q: "HIK" }));
    await hub.receive(alice, JSON.stringify({ type: "search", reqId: "r2", q: "%" }));

    const [first, second] = alice.of("search_result");
    expect(first.rooms.map((r) => r.roomId)).toEqual(["hik", "hiking"]);
    expect(second.rooms.map((r) => r.roomId)).toEqual(["100%"]);
  });

  it("hello replaces memberships, so a room left while offline stops getting messages", async () => {
    const alice = await connect("alice");
    const bob = await connect("bob");
    hub.disconnected(bob);
    await connect("bob", []); // reconnects without the room

    await send(alice, "m1");
    expect(await store.members("hiking")).toEqual(["alice"]);
  });

  it("answers join and leave that carry a reqId once the change is stored, and is fine with retries", async () => {
    const alice = await connect("alice", []);
    const books = { roomId: "books", roomName: "Books" };

    await hub.receive(alice, JSON.stringify({ type: "join", ...books, reqId: "j1" }));
    await hub.receive(alice, JSON.stringify({ type: "join", ...books, reqId: "j2" })); // a retry after a lost reply
    expect(alice.of("join_result")).toEqual([
      { type: "join_result", reqId: "j1", room: books },
      { type: "join_result", reqId: "j2", room: books },
    ]);
    expect(await store.isMember("alice", "books")).toBe(true);

    await hub.receive(alice, JSON.stringify({ type: "leave", roomId: "books", reqId: "l1" }));
    await hub.receive(alice, JSON.stringify({ type: "leave", roomId: "books", reqId: "l2" }));
    expect(alice.of("leave_result")).toEqual([
      { type: "leave_result", reqId: "l1", roomId: "books" },
      { type: "leave_result", reqId: "l2", roomId: "books" },
    ]);
    expect(await store.isMember("alice", "books")).toBe(false);
  });

  it("welcomes a v4 hello with its version, and sends nothing new to older apps", async () => {
    const v4 = new FakeConn();
    hub.attach(v4, "alice", "sid-a", "ALICE");
    await hub.receive(v4, JSON.stringify({ type: "hello", rooms: [hiking], v: 4 }));
    expect(v4.frames).toEqual([{ type: "welcome", v: 5 }]);

    const v3 = new FakeConn();
    hub.attach(v3, "bob", "sid-b", "BOB");
    await hub.receive(v3, JSON.stringify({ type: "hello", rooms: [hiking], v: 3 }));
    expect(v3.frames).toEqual([]);
  });

  it("keeps join and leave without a reqId fire-and-forget", async () => {
    const alice = await connect("alice", []);
    await hub.receive(alice, JSON.stringify({ type: "join", roomId: "books", roomName: "Books" }));
    await hub.receive(alice, JSON.stringify({ type: "leave", roomId: "books" }));
    expect(alice.frames).toEqual([]);
  });

  it("answers a frame that fails on the server with an internal error carrying its reqId or message id", async () => {
    const alice = await connect("alice");
    const broken = () => Promise.reject(new Error("db down"));
    store.addMember = broken;
    await expect(
      hub.receive(alice, JSON.stringify({ type: "join", roomId: "books", roomName: "Books", reqId: "j1" }))
    ).rejects.toThrow("db down");
    store.getMessage = broken;
    await expect(send(alice, "m1")).rejects.toThrow("db down");

    expect(alice.of("error")).toEqual([
      { type: "error", code: "internal", reqId: "j1" },
      { type: "error", code: "internal", id: "m1" },
    ]);
  });

  it("closes connections that flood it", async () => {
    const alice = await connect("alice");
    for (let i = 0; i < 120; i++) await hub.receive(alice, JSON.stringify({ type: "leave", roomId: "x" }));
    expect(alice.closed?.reason).toBe("rate limit");
  });
});

describe("Hub (anonymous mode, AUTH_REQUIRED=false)", () => {
  it("trusts hello.userId and the sender's name, like protocol v1", async () => {
    const store = new SqliteStores(":memory:");
    const hub = new Hub({
      store,
      devices: store,
      push: new FakePush(),
      seq: new MemorySeq((r) => store.lastSeq(r)),
      limiter: new MemoryRateLimiter(),
      authRequired: false,
      now: () => 1_000,
    });
    const alice = new FakeConn();
    const bob = new FakeConn();
    await hub.receive(alice, JSON.stringify({ type: "hello", userId: "alice", name: "Alice", rooms: [hiking] }));
    await hub.receive(bob, JSON.stringify({ type: "hello", userId: "bob", name: "Bob", rooms: [hiking] }));
    await hub.receive(alice, JSON.stringify({ type: "send", id: "m1", ...hiking, senderName: "Alice", text: "hi", sentAt: 0 }));
    expect(bob.of("msg")[0]).toMatchObject({ senderId: "alice", senderName: "Alice", seq: 1 });
  });

  it("requires hello first and rejects malformed frames", async () => {
    const store = new SqliteStores(":memory:");
    const hub = new Hub({
      store, devices: store, push: new FakePush(), seq: new MemorySeq(async () => 0),
      limiter: new MemoryRateLimiter(), authRequired: false,
    });
    const conn = new FakeConn();
    await hub.receive(conn, JSON.stringify({ type: "search", reqId: "r1", q: "x" }));
    await hub.receive(conn, "{not json");
    expect(conn.of("error").map((e) => e.code)).toEqual(["hello_first", "bad_frame"]);
  });
});

describe("protocol", () => {
  it("rejects rooms whose id does not match their name", () => {
    expect(parseClientFrame(JSON.stringify({ type: "join", roomId: "other", roomName: "Hiking" }))).toBeNull();
    expect(parseClientFrame(JSON.stringify({ type: "join", roomId: "hiking", roomName: " Hiking " }))).not.toBeNull();
  });

  it("accepts join and leave with or without a reqId, and rejects a bad one", () => {
    expect(parseClientFrame(JSON.stringify({ type: "join", ...hiking, reqId: "r1" }))).not.toBeNull();
    expect(parseClientFrame(JSON.stringify({ type: "join", ...hiking }))).not.toBeNull();
    expect(parseClientFrame(JSON.stringify({ type: "leave", roomId: "hiking", reqId: "r1" }))).not.toBeNull();
    expect(parseClientFrame(JSON.stringify({ type: "leave", roomId: "hiking", reqId: 5 }))).toBeNull();
    expect(parseClientFrame(JSON.stringify({ type: "join", ...hiking, reqId: "" }))).toBeNull();
  });

  it("accepts a v2 hello without userId and sync cursors by seq or time", () => {
    expect(parseClientFrame(JSON.stringify({ type: "hello", rooms: [], v: 2 }))).not.toBeNull();
    expect(parseClientFrame(JSON.stringify({ type: "sync", rooms: [{ roomId: "a", sinceSeq: 3 }, { roomId: "b", since: 9 }] }))).not.toBeNull();
    expect(parseClientFrame(JSON.stringify({ type: "sync", rooms: [{ roomId: "a" }] }))).toBeNull();
  });
});

describe("pushData", () => {
  it("uses string values the app's ChatPushPayload understands", () => {
    const data = pushData({ type: "msg", id: "m1", roomId: "hiking", roomName: "Hiking", senderId: "a", senderName: "A", text: "hi", sentAt: 7, seq: 3 });
    expect(data).toEqual({ type: "chat_msg", id: "m1", roomId: "hiking", roomName: "Hiking", senderId: "a", senderName: "A", text: "hi", sentAt: "7", seq: "3" });
  });
});

describe("JPushSender", () => {
  const message = {
    type: "msg" as const,
    id: "m1",
    roomId: "hiking club",
    roomName: "Hiking Club",
    senderId: "alex",
    senderName: "Alex",
    text: "Saturday?",
    sentAt: 7,
    seq: 1,
  };

  function sender(responses: Record<string, { status: number; body: object }>) {
    const requests: { url: string; init: RequestInit }[] = [];
    const fakeFetch = (async (url: string, init: RequestInit) => {
      requests.push({ url, init });
      const rid = JSON.parse(init.body as string).audience.registration_id[0];
      const r = responses[rid] ?? { status: 200, body: { sendno: "0", msg_id: "1" } };
      return new Response(JSON.stringify(r.body), { status: r.status });
    }) as unknown as typeof fetch;
    const s = new JPushSender({ appKey: "key", masterSecret: "secret", androidPackage: "com.example.app", fetch: fakeFetch });
    return { s, requests };
  }

  it("sends one notification per registration id with basic auth and the chat payload in extras", async () => {
    const { s, requests } = sender({});
    await s.send(
      [
        { userId: "a", deviceId: "d", provider: "jpush", token: "rid-1" },
        { userId: "b", deviceId: "d", provider: "jpush", token: "rid-2" },
      ],
      message
    );

    expect(requests.map((r) => r.url)).toEqual(["https://api.jpush.cn/v3/push", "https://api.jpush.cn/v3/push"]);
    const headers = requests[0].init.headers as Record<string, string>;
    expect(headers.Authorization).toBe("Basic " + Buffer.from("key:secret").toString("base64"));
    const body = JSON.parse(requests[0].init.body as string);
    expect(body.audience).toEqual({ registration_id: ["rid-1"] });
    expect(body.notification.android.title).toBe("Hiking Club");
    expect(body.notification.android.alert).toBe("Alex: Saturday?");
    expect(body.notification.android.extras).toEqual(pushData(message));
    expect(body.options.third_party_channel.vivo).toEqual({ classification: 1 });
  });

  it("opens the room through an explicit intent with the encoded room id", () => {
    expect(openRoomIntent("com.example.app", "hiking club")).toBe(
      "intent:#Intent;action=com.example.app.action.OPEN_CHAT_ROOM;" +
        "component=com.example.app/com.example.app.MainActivity;launchFlags=0x14000000;" +
        "S.com.example.feature.chat.EXTRA_ROOM_ID=hiking%20club;end"
    );
  });

  it("cuts long text so the payload stays under JPush's size limit", () => {
    const { s } = sender({});
    const body = s.body("rid", { ...message, text: "长".repeat(2000) }) as any;
    expect(body.notification.android.alert.length).toBeLessThanOrEqual(101);
    expect(Buffer.byteLength(JSON.stringify(body.notification))).toBeLessThan(4000);
  });

  it("adds the Xiaomi and OPPO channel ids only when configured", () => {
    const plain = new JPushSender({ appKey: "k", masterSecret: "s", androidPackage: "p" }).body("rid", message) as any;
    expect(Object.keys(plain.options.third_party_channel)).toEqual(["vivo"]);
    const withIds = new JPushSender({
      appKey: "k", masterSecret: "s", androidPackage: "p", xiaomiChannelId: "mi-im", oppoChannelId: "op-im",
    }).body("rid", message) as any;
    expect(withIds.options.third_party_channel.xiaomi).toEqual({ channel_id: "mi-im" });
    expect(withIds.options.third_party_channel.oppo).toEqual({ channel_id: "op-im" });
  });

  it("reports registration ids JPush has no target for, and not other failures", async () => {
    const { s } = sender({
      gone: { status: 400, body: { error: { code: 1011, message: "cannot find user by this audience" } } },
      busy: { status: 429, body: { error: { code: 2002, message: "Rate limit exceeded" } } },
    });
    const invalid = await s.send(
      [
        { userId: "a", deviceId: "d", provider: "jpush", token: "gone" },
        { userId: "b", deviceId: "d", provider: "jpush", token: "busy" },
        { userId: "c", deviceId: "d", provider: "jpush", token: "fine" },
      ],
      message
    );
    expect(invalid).toEqual(["gone"]);
  });
});

describe("register_push", () => {
  it("accepts fcm, hms and jpush, and rejects anything else", () => {
    for (const provider of ["fcm", "hms", "jpush"]) {
      expect(parseClientFrame(JSON.stringify({ type: "register_push", provider, token: "t" }))).not.toBeNull();
    }
    expect(parseClientFrame(JSON.stringify({ type: "register_push", provider: "apns", token: "t" }))).toBeNull();
  });
});
