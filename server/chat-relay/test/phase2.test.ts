import { readFileSync } from "node:fs";
import { afterEach, describe, expect, it } from "vitest";
import { loadConfig, type Config } from "../src/config.js";
import type { Connection } from "../src/hub.js";
import { LIMITS, cleanName, toRoomId, type ServerFrame } from "../src/protocol.js";
import { LIMITS_RATE } from "../src/ratelimit/index.js";
import { createRelay, type Relay } from "../src/server.js";

const testConfig = (overrides: Partial<Config> = {}): Config => ({
  ...loadConfig({}),
  dbPath: ":memory:",
  scryptCost: 1 << 10,
  ...overrides,
});

const PASSWORD = "correct horse";

let relay: Relay | undefined;
afterEach(async () => {
  await relay?.close();
  relay = undefined;
});

const request = (method: "GET" | "POST" | "PUT" | "PATCH" | "DELETE", url: string, payload?: object, token?: string, ip = "127.0.0.1") =>
  relay!.app.inject({
    method,
    url,
    ...(payload ? { payload } : {}),
    headers: token ? { authorization: `Bearer ${token}` } : {},
    remoteAddress: ip,
  });
const post = (url: string, payload: object, token?: string, ip?: string) => request("POST", url, payload, token, ip);
const register = async (email: string, deviceId = "phone", displayName = email.split("@")[0]) =>
  (await post("/v1/auth/register", { email, password: PASSWORD, displayName, deviceId })).json();
const login = (email: string, password = PASSWORD, deviceId = "phone", ip?: string) =>
  post("/v1/auth/login", { email, password, deviceId }, undefined, ip);

/** A socket stand-in that records what the server sent it. */
function socket() {
  const frames: ServerFrame[] = [];
  let closed: number | undefined;
  const conn: Connection = { send: (f) => frames.push(f), close: (code) => (closed = code) };
  return { conn, frames, closedWith: () => closed };
}

/** Attaches a socket for [userId] and says hello (protocol v4) with [rooms]. */
async function connect(userId: string, rooms: string[] = [], sid = `sid-${userId}`, name = userId) {
  const s = socket();
  relay!.hub.attach(s.conn, userId, sid, name);
  await relay!.hub.receive(s.conn, JSON.stringify({ type: "hello", v: 4, deviceId: "d", rooms: rooms.map((r) => ({ roomId: r, roomName: r })) }));
  return s;
}
const frame = (s: ReturnType<typeof socket>, conn: Connection, f: object) => relay!.hub.receive(conn, JSON.stringify(f));

describe("REST checks the session (fix 8)", () => {
  it("an access token stops working everywhere once its device signs out", async () => {
    relay = await createRelay(testConfig());
    const a = await register("a@example.test");
    expect((await request("GET", "/v1/me", undefined, a.accessToken)).statusCode).toBe(200);
    expect((await post("/v1/auth/logout", {}, a.accessToken)).statusCode).toBe(204);

    expect((await request("GET", "/v1/me", undefined, a.accessToken)).statusCode).toBe(401);
    expect((await request("GET", "/v1/auth/session", undefined, a.accessToken)).statusCode).toBe(401);
    expect((await request("PUT", "/v1/rooms/r/membership", { roomName: "r" }, a.accessToken)).statusCode).toBe(401);
    expect((await request("PATCH", "/v1/me", { displayName: "x" }, a.accessToken)).statusCode).toBe(401);
    expect((await post("/v1/auth/logout-all", {}, a.accessToken)).statusCode).toBe(401);
  });
});

describe("wrong passwords per account (fix 5)", () => {
  it("locks the account after 5 wrong passwords, whatever IP they come from", async () => {
    relay = await createRelay(testConfig());
    await register("a@example.test");
    for (let i = 0; i < LIMITS_RATE.passwordFailuresPerAccount; i++) {
      expect((await login("a@example.test", "wrong password", "phone", `10.0.0.${i + 1}`)).statusCode).toBe(401);
    }
    // Even the right password, from yet another IP, now waits.
    const locked = await login("a@example.test", PASSWORD, "phone", "10.0.1.1");
    expect(locked.statusCode).toBe(429);
    expect(Number(locked.headers["retry-after"])).toBeGreaterThan(60);
  });

  it("only failures count: the owner signing in again and again isn't locked", async () => {
    relay = await createRelay(testConfig());
    await register("a@example.test");
    for (let i = 0; i < 4; i++) {
      expect((await login("a@example.test", "wrong password", "phone", `10.0.0.${i + 1}`)).statusCode).toBe(401);
    }
    for (let i = 0; i < 4; i++) {
      expect((await login("a@example.test", PASSWORD, "phone", `10.0.2.${i + 1}`)).statusCode).toBe(200);
    }
  });

  it("an unknown email is limited the same way, so the answers don't tell which emails exist", async () => {
    relay = await createRelay(testConfig());
    for (let i = 0; i < LIMITS_RATE.passwordFailuresPerAccount; i++) {
      expect((await login("nobody@example.test", "x", "phone", `10.0.0.${i + 1}`)).statusCode).toBe(401);
    }
    expect((await login("nobody@example.test", "x", "phone", "10.0.1.1")).statusCode).toBe(429);
  });
});

describe("names (fix 9)", () => {
  const cases = JSON.parse(readFileSync(new URL("./fixtures/names.json", import.meta.url), "utf8")) as {
    name: string;
    input: string;
    clean: string;
    roomId: string;
  }[];

  it.each(cases)("$name", ({ input, clean, roomId }) => {
    expect(cleanName(input)).toBe(clean);
    expect(toRoomId(input)).toBe(roomId);
  });

  it("display names lose invisible characters and keep emoji", async () => {
    relay = await createRelay(testConfig());
    const a = await register("a@example.test", "phone", "\u202eadmin 🍕");
    expect(a.user.displayName).toBe("admin 🍕");
    const renamed = await request("PATCH", "/v1/me", { displayName: "Al\u200bice 👨\u200d👩\u200d👧" }, a.accessToken);
    expect(renamed.json().displayName).toBe("Alice 👨\u200d👩\u200d👧");
    const invisible = await post("/v1/auth/register", { email: "b@example.test", password: PASSWORD, displayName: "\u200b\u2060", deviceId: "p" });
    expect(invisible.json().error.code).toBe("invalid_display_name");
  });

  it("refuses a room whose id was computed with the invisible characters left in", async () => {
    relay = await createRelay(testConfig());
    const s = await connect("u1");
    await frame(s, s.conn, { type: "join", reqId: "j1", roomId: "a\u200bb", roomName: "a\u200bb" });
    expect(s.frames.at(-1)).toMatchObject({ type: "error", code: "bad_frame" });
    await frame(s, s.conn, { type: "join", reqId: "j2", roomId: "ab", roomName: "a\u200bb" });
    expect(s.frames.at(-1)).toMatchObject({ type: "join_result", reqId: "j2", room: { roomId: "ab", roomName: "ab" } });
  });
});

describe("room limits (fix 7)", () => {
  it("allows 20 new rooms an hour per user; joining existing rooms stays free", async () => {
    relay = await createRelay(testConfig());
    const s = await connect("u1");
    for (let i = 0; i < LIMITS_RATE.roomCreatesPerHour; i++) {
      await frame(s, s.conn, { type: "create", reqId: `c${i}`, roomId: `room ${i}`, roomName: `room ${i}` });
      expect(s.frames.at(-1)).toMatchObject({ type: "create_result", created: true });
    }
    await frame(s, s.conn, { type: "create", reqId: "c-over", roomId: "one more", roomName: "one more" });
    const refused = s.frames.at(-1) as { type: string; code: string; reqId: string; retryAfterMs: number };
    expect(refused).toMatchObject({ type: "error", code: "rate_limited", reqId: "c-over" });
    expect(refused.retryAfterMs).toBeGreaterThan(0);

    await frame(s, s.conn, { type: "join", reqId: "j-new", roomId: "also new", roomName: "also new" });
    expect(s.frames.at(-1)).toMatchObject({ type: "error", code: "rate_limited", reqId: "j-new" });

    // Someone else's room: joining it isn't creating anything.
    const other = await connect("u2");
    await frame(other, other.conn, { type: "create", reqId: "o", roomId: "theirs", roomName: "theirs" });
    await frame(s, s.conn, { type: "join", reqId: "j-old", roomId: "theirs", roomName: "theirs" });
    expect(s.frames.at(-1)).toMatchObject({ type: "join_result", reqId: "j-old" });
    // Creating a name that exists answers created: false, also over the limit.
    await frame(s, s.conn, { type: "create", reqId: "c-old", roomId: "room 0", roomName: "room 0" });
    expect(s.frames.at(-1)).toMatchObject({ type: "create_result", created: true }); // its own room: a retry
  });

  it("a send to a new room over the limit fails that message as rate-limited", async () => {
    relay = await createRelay(testConfig());
    const s = await connect("u1");
    for (let i = 0; i < LIMITS_RATE.roomCreatesPerHour; i++) {
      await frame(s, s.conn, { type: "join", reqId: `j${i}`, roomId: `r${i}`, roomName: `r${i}` });
    }
    await frame(s, s.conn, { type: "send", id: "m1", roomId: "brand new", roomName: "brand new", senderName: "x", text: "hi", sentAt: 0 });
    expect(s.frames.at(-1)).toMatchObject({ type: "error", code: "rate_limited", id: "m1" });
    expect(await relay!.stores.chat.getRoom("brand new")).toBeUndefined();
    // Sending to a room it's in is unaffected.
    await frame(s, s.conn, { type: "send", id: "m2", roomId: "r0", roomName: "r0", senderName: "x", text: "hi", sentAt: 0 });
    expect(s.frames.at(-1)).toMatchObject({ type: "ack", id: "m2" });
  });

  it("a hello with many new rooms creates at most 20 and keeps every existing one", async () => {
    relay = await createRelay(testConfig());
    await relay!.hub.joinRoom("someone", { roomId: "existing", roomName: "existing" });
    const names = ["existing", ...Array.from({ length: 100 }, (_, i) => `new ${i}`)];
    await connect("u1", names);
    const rooms = new Set(
      (await relay!.stores.chat.syncRooms("u1", names.map((roomId) => ({ roomId, sinceSeq: 0 })), 1)).map((r) => r.roomId)
    );
    expect(rooms.has("existing")).toBe(true);
    expect(rooms.size).toBe(1 + LIMITS_RATE.roomCreatesPerHour);
  });

  it(`caps memberships at ${LIMITS.membershipsPerUser}`, async () => {
    relay = await createRelay(testConfig());
    const rooms = Array.from({ length: LIMITS.membershipsPerUser }, (_, i) => ({ roomId: `r${i}`, roomName: `r${i}` }));
    await relay!.stores.chat.setMemberships("u1", rooms, 0);
    await relay!.hub.joinRoom("someone", { roomId: "extra", roomName: "extra" });
    const s = socket();
    relay!.hub.attach(s.conn, "u1", "sid", "u1");
    await frame(s, s.conn, { type: "join", reqId: "j", roomId: "extra", roomName: "extra" });
    expect(s.frames.at(-1)).toMatchObject({ type: "error", code: "too_many_rooms", reqId: "j" });
    // Joining a room it's already in still answers.
    await frame(s, s.conn, { type: "join", reqId: "j0", roomId: "r0", roomName: "r0" });
    expect(s.frames.at(-1)).toMatchObject({ type: "join_result", reqId: "j0" });
  });

  it("REST joins answer 429 over the creation limit and 409 over the membership cap", async () => {
    relay = await createRelay(testConfig());
    const a = await register("a@example.test");
    for (let i = 0; i < LIMITS_RATE.roomCreatesPerHour; i++) await relay!.hub.joinRoom(a.user.id, { roomId: `r${i}`, roomName: `r${i}` });
    const over = await request("PUT", "/v1/rooms/new%20one/membership", { roomName: "new one" }, a.accessToken);
    expect(over.statusCode).toBe(429);
    expect(over.headers["retry-after"]).toBeDefined();

    const rooms = Array.from({ length: LIMITS.membershipsPerUser }, (_, i) => ({ roomId: `m${i}`, roomName: `m${i}` }));
    await relay!.stores.chat.setMemberships(a.user.id, rooms, 0);
    await relay!.hub.joinRoom("someone", { roomId: "extra", roomName: "extra" });
    const full = await request("PUT", "/v1/rooms/extra/membership", { roomName: "extra" }, a.accessToken);
    expect(full.statusCode).toBe(409);
    expect(full.json().error.code).toBe("too_many_rooms");
  });
});

describe("change password (fix 3)", () => {
  const change = (token: string, currentPassword: string, newPassword: string, deviceId = "phone") =>
    post("/v1/auth/password", { currentPassword, newPassword, deviceId }, token);
  const putDevice = (token: string, deviceId: string) =>
    request("PUT", `/v1/devices/${deviceId}`, { provider: "fcm", token: `fcm-${deviceId}` }, token);

  it("signs out every other device and gives this one new tokens", async () => {
    relay = await createRelay(testConfig());
    const phone = await register("a@example.test", "phone");
    const tablet = (await login("a@example.test", PASSWORD, "tablet")).json();
    await putDevice(phone.accessToken, "phone");
    await putDevice(tablet.accessToken, "tablet");
    const tabletSocket = socket();
    relay!.hub.attach(tabletSocket.conn, phone.user.id, "tablet-sid-unknown", "a");

    const changed = await change(phone.accessToken, PASSWORD, "new password 1");
    expect(changed.statusCode).toBe(200);
    const bundle = changed.json();
    expect(bundle.accessToken).toBeDefined();
    expect(bundle.user.email).toBe("a@example.test");

    // The tablet: its tokens are dead and its socket closed.
    expect((await request("GET", "/v1/me", undefined, tablet.accessToken)).statusCode).toBe(401);
    expect((await post("/v1/auth/refresh", { refreshToken: tablet.refreshToken })).statusCode).toBe(401);
    expect(tabletSocket.closedWith()).toBe(4401);
    // The phone: the old tokens are dead too, the new ones work.
    expect((await request("GET", "/v1/me", undefined, phone.accessToken)).statusCode).toBe(401);
    expect((await request("GET", "/v1/me", undefined, bundle.accessToken)).statusCode).toBe(200);
    expect((await post("/v1/auth/refresh", { refreshToken: bundle.refreshToken })).statusCode).toBe(200);
    // Only the phone keeps its push registration.
    expect((await relay!.stores.devices.forUsers([phone.user.id])).map((d) => d.deviceId)).toEqual(["phone"]);
    // And only the new password signs in.
    expect((await login("a@example.test", PASSWORD, "tablet", "10.0.0.9")).statusCode).toBe(401);
    expect((await login("a@example.test", "new password 1", "tablet", "10.0.0.9")).statusCode).toBe(200);
  });

  it("refuses a wrong current password with 403 (not 401, which the app takes for an expired session)", async () => {
    relay = await createRelay(testConfig());
    const a = await register("a@example.test");
    const wrong = await change(a.accessToken, "not it", "new password 1");
    expect(wrong.statusCode).toBe(403);
    expect(wrong.json().error.code).toBe("wrong_password");
    expect((await request("GET", "/v1/me", undefined, a.accessToken)).statusCode).toBe(200);
  });

  it("counts wrong current passwords against the account", async () => {
    relay = await createRelay(testConfig());
    const a = await register("a@example.test");
    for (let i = 0; i < LIMITS_RATE.passwordFailuresPerAccount; i++) {
      expect((await change(a.accessToken, "not it", "new password 1")).statusCode).toBe(403);
    }
    expect((await change(a.accessToken, PASSWORD, "new password 1")).statusCode).toBe(429);
    expect((await login("a@example.test", PASSWORD, "tablet", "10.0.0.9")).statusCode).toBe(429);
  });

  it("checks the new password's length like registration", async () => {
    relay = await createRelay(testConfig());
    const a = await register("a@example.test");
    expect((await change(a.accessToken, PASSWORD, "short")).statusCode).toBe(400);
  });
});

describe("delete account (fix 3)", () => {
  const remove = (token: string, password: string) => request("DELETE", "/v1/me", { password }, token);

  it("deletes the account; its email can register again", async () => {
    relay = await createRelay(testConfig());
    const a = await register("a@example.test");
    await request("PUT", "/v1/devices/phone", { provider: "fcm", token: "fcm-a" }, a.accessToken);
    await relay!.hub.joinRoom(a.user.id, { roomId: "r", roomName: "r" });
    const own = socket();
    relay!.hub.attach(own.conn, a.user.id, "sid", "a");

    expect((await remove(a.accessToken, "wrong")).statusCode).toBe(403);
    expect((await remove(a.accessToken, PASSWORD)).statusCode).toBe(204);

    expect(own.closedWith()).toBe(4401);
    expect((await request("GET", "/v1/me", undefined, a.accessToken)).statusCode).toBe(401);
    expect((await post("/v1/auth/refresh", { refreshToken: a.refreshToken })).statusCode).toBe(401);
    expect((await login("a@example.test", PASSWORD, "phone", "10.0.0.9")).statusCode).toBe(401);
    expect(await relay!.stores.devices.forUsers([a.user.id])).toEqual([]);
    expect(await relay!.stores.chat.members("r")).toEqual([]);
    const again = await post("/v1/auth/register", { email: "a@example.test", password: PASSWORD, displayName: "new a", deviceId: "p" });
    expect(again.statusCode).toBe(201);
    expect(again.json().user.id).not.toBe(a.user.id);
  });

  it("keeps the messages under their name and tells the room the sender was deleted", async () => {
    relay = await createRelay(testConfig());
    const a = await register("a@example.test", "phone", "Alice");
    const aSocket = await connect(a.user.id, ["r"], "a-sid", "Alice");
    await frame(aSocket, aSocket.conn, { type: "send", id: "m1", roomId: "r", roomName: "r", senderName: "x", text: "hello", sentAt: 0 });

    const bob = await connect("bob", ["r"]);
    const outsider = await connect("carol", ["elsewhere"]);
    expect((await remove(a.accessToken, PASSWORD)).statusCode).toBe(204);

    // Connected members of the room hear about it at once; others don't.
    expect(bob.frames.at(-1)).toEqual({ type: "user_deleted", userId: a.user.id });
    expect(outsider.frames.some((f) => f.type === "user_deleted")).toBe(false);

    // A later sync flags the message and lists the deleted sender for the room.
    bob.frames.length = 0;
    await frame(bob, bob.conn, { type: "sync", rooms: [{ roomId: "r", sinceSeq: 0 }] });
    expect(bob.frames[0]).toMatchObject({ type: "msg", id: "m1", senderName: "Alice", senderDeleted: true });
    expect(bob.frames.at(-1)).toMatchObject({ type: "sync_done", roomId: "r", deletedSenders: [a.user.id] });

    // And so does history.
    bob.frames.length = 0;
    await frame(bob, bob.conn, { type: "history", reqId: "h", roomId: "r", beforeSeq: 100 });
    expect(bob.frames.at(-1)).toMatchObject({
      type: "history_result",
      messages: [{ id: "m1", senderName: "Alice", senderDeleted: true }],
    });
  });

  it("leaves other senders' messages unflagged", async () => {
    relay = await createRelay(testConfig());
    const bob = await connect("bob", ["r"]);
    await frame(bob, bob.conn, { type: "send", id: "m1", roomId: "r", roomName: "r", senderName: "x", text: "hi", sentAt: 0 });
    bob.frames.length = 0;
    await frame(bob, bob.conn, { type: "sync", rooms: [{ roomId: "r", sinceSeq: 0 }] });
    expect(bob.frames[0]).not.toHaveProperty("senderDeleted");
    expect(bob.frames.at(-1)).not.toHaveProperty("deletedSenders");
  });
});
