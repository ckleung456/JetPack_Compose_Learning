import { beforeEach, describe, expect, it } from "vitest";
import { Hub, type Connection } from "../src/hub.js";
import type { MsgFrame, ServerFrame } from "../src/protocol.js";
import { parseClientFrame } from "../src/protocol.js";
import type { PushSender } from "../src/push.js";
import { JPushSender, openRoomIntent, pushData } from "../src/push.js";
import { Store, type Device } from "../src/store.js";

class FakeConn implements Connection {
  frames: ServerFrame[] = [];
  closed?: string;
  userId?: string;
  send(frame: ServerFrame) {
    this.frames.push(frame);
  }
  close(_code: number, reason: string) {
    this.closed = reason;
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

describe("Hub", () => {
  let store: Store;
  let push: FakePush;
  let hub: Hub;
  let clock: number;

  const connect = async (userId: string, rooms = [hiking]) => {
    const conn = new FakeConn();
    await hub.receive(conn, JSON.stringify({ type: "hello", userId, name: userId, rooms }));
    return conn;
  };
  const send = (conn: FakeConn, id: string, text = "hi") =>
    hub.receive(conn, JSON.stringify({ type: "send", id, ...hiking, senderName: conn.userId, text, sentAt: 0 }));

  beforeEach(() => {
    store = new Store(":memory:");
    push = new FakePush();
    clock = 1_000;
    hub = new Hub(store, push, () => clock);
  });

  it("acks the sender and relays to other online members", async () => {
    const alice = await connect("alice");
    const bob = await connect("bob");

    await send(alice, "m1");

    expect(alice.of("ack")).toEqual([{ type: "ack", id: "m1", sentAt: 1_000 }]);
    expect(alice.of("msg")).toEqual([]);
    expect(bob.of("msg")[0]).toMatchObject({ id: "m1", senderId: "alice", roomName: "Hiking" });
    expect(push.sent).toEqual([]);
  });

  it("pushes to members without a connection, and forgets invalid tokens", async () => {
    const alice = await connect("alice");
    const bob = await connect("bob");
    await hub.receive(bob, JSON.stringify({ type: "register_push", provider: "hms", token: "bob-token" }));
    hub.disconnected(bob); // app went to the background

    push.invalid = ["bob-token"];
    await send(alice, "m1");

    expect(push.sent[0].devices).toEqual([{ userId: "bob", provider: "hms", token: "bob-token" }]);
    expect(store.devices(["bob"])).toEqual([]);
  });

  it("does not duplicate a resent message, and re-acks it", async () => {
    const alice = await connect("alice");
    await send(alice, "m1");
    clock = 5_000;
    await send(alice, "m1");

    expect(alice.of("ack").map((a) => a.sentAt)).toEqual([1_000, 1_000]);
    expect(store.messagesSince("hiking", 0)).toHaveLength(1);
  });

  it("gives every message a strictly increasing server time", async () => {
    const alice = await connect("alice");
    await send(alice, "m1");
    await send(alice, "m2"); // same clock
    expect(alice.of("ack").map((a) => a.sentAt)).toEqual([1_000, 1_001]);
  });

  it("syncs only messages after the cursor, and only for the user's rooms", async () => {
    const alice = await connect("alice");
    await send(alice, "m1");
    clock = 2_000;
    await send(alice, "m2");

    const bob = await connect("bob");
    await hub.receive(bob, JSON.stringify({ type: "sync", rooms: [{ roomId: "hiking", since: 1_000 }] }));
    expect(bob.of("msg").map((m) => m.id)).toEqual(["m2"]);

    const carol = await connect("carol", []);
    await hub.receive(carol, JSON.stringify({ type: "sync", rooms: [{ roomId: "hiking", since: 0 }] }));
    expect(carol.of("msg")).toEqual([]);
  });

  it("reports whether a created room already existed", async () => {
    const alice = await connect("alice", []);
    await hub.receive(alice, JSON.stringify({ type: "create", reqId: "r1", roomId: "book club", roomName: "Book Club" }));
    await hub.receive(alice, JSON.stringify({ type: "create", reqId: "r2", roomId: "book club", roomName: "BOOK club" }));

    expect(alice.of("create_result")).toEqual([
      { type: "create_result", reqId: "r1", created: true, room: { roomId: "book club", roomName: "Book Club" } },
      { type: "create_result", reqId: "r2", created: false, room: { roomId: "book club", roomName: "Book Club" } },
    ]);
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
    expect(store.members("hiking")).toEqual(["alice"]);
  });

  it("requires hello first and rejects malformed frames", async () => {
    const conn = new FakeConn();
    await hub.receive(conn, JSON.stringify({ type: "search", reqId: "r1", q: "x" }));
    await hub.receive(conn, "{not json");
    expect(conn.of("error").map((e) => e.code)).toEqual(["hello_first", "bad_frame"]);
  });

  it("rejects rooms whose id does not match their name", () => {
    expect(parseClientFrame(JSON.stringify({ type: "join", roomId: "other", roomName: "Hiking" }))).toBeNull();
    expect(parseClientFrame(JSON.stringify({ type: "join", roomId: "hiking", roomName: " Hiking " }))).not.toBeNull();
  });

  it("closes connections that flood it", async () => {
    const alice = await connect("alice");
    for (let i = 0; i < 120; i++) await hub.receive(alice, JSON.stringify({ type: "leave", roomId: "x" }));
    expect(alice.closed).toBe("rate limit");
  });
});

describe("pushData", () => {
  it("uses string values the app's ChatPushPayload understands", () => {
    const data = pushData({ type: "msg", id: "m1", roomId: "hiking", roomName: "Hiking", senderId: "a", senderName: "A", text: "hi", sentAt: 7 });
    expect(data).toEqual({ type: "chat_msg", id: "m1", roomId: "hiking", roomName: "Hiking", senderId: "a", senderName: "A", text: "hi", sentAt: "7" });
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
        { userId: "a", provider: "jpush", token: "rid-1" },
        { userId: "b", provider: "jpush", token: "rid-2" },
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
        { userId: "a", provider: "jpush", token: "gone" },
        { userId: "b", provider: "jpush", token: "busy" },
        { userId: "c", provider: "jpush", token: "fine" },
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
