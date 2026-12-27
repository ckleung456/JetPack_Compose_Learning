import { afterEach, describe, expect, it } from "vitest";
import WebSocket from "ws";
import { loadConfig, type Config } from "../src/config.js";
import { forwardedFor, parseTrustProxy, trustFunction } from "../src/http/proxy.js";
import type { PushSender } from "../src/push.js";
import { createRelay, type Relay } from "../src/server.js";
import type { Device } from "../src/store/types.js";

const testConfig = (overrides: Partial<Config> = {}): Config => ({
  ...loadConfig({}),
  dbPath: ":memory:",
  scryptCost: 1 << 10,
  ...overrides,
});

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

/** Records which installs each push went to. */
function recordingPush() {
  const sent: Device[][] = [];
  const push: PushSender = {
    send: async (devices) => {
      sent.push(devices);
      return [];
    },
  };
  return { push, sent };
}

describe("signed-out devices get no pushes", () => {
  let relay: Relay;
  afterEach(async () => {
    await relay?.close();
  });

  const post = (url: string, payload: object, token?: string) =>
    relay.app.inject({ method: "POST", url, payload, headers: token ? { authorization: `Bearer ${token}` } : {} });
  const register = async (email: string, deviceId: string) =>
    (await post("/v1/auth/register", { email, password: "correct horse", displayName: email, deviceId })).json();
  const login = async (email: string, deviceId: string) =>
    (await post("/v1/auth/login", { email, password: "correct horse", deviceId })).json();
  const putDevice = (token: string, deviceId: string, pushToken: string) =>
    relay.app.inject({
      method: "PUT",
      url: `/v1/devices/${deviceId}`,
      payload: { provider: "fcm", token: pushToken },
      headers: { authorization: `Bearer ${token}` },
    });
  const devicesOf = async (userId: string) => (await relay.stores.devices.forUsers([userId])).map((d) => d.deviceId);

  /** [sender] sends one message to room "r", which [recipient] is in and not connected to. */
  async function sendToRoom(sender: { user: { id: string } }, recipient: { user: { id: string } }) {
    await relay.hub.joinRoom(recipient.user.id, { roomId: "r", roomName: "r" });
    const conn = { send: () => {}, close: () => {} };
    relay.hub.attach(conn, sender.user.id, "sid", "Sender");
    await relay.hub.receive(
      conn,
      JSON.stringify({ type: "send", id: `m-${Math.random()}`, roomId: "r", roomName: "r", senderName: "S", text: "secret", sentAt: 0 })
    );
    await relay.hub.flushPushes();
  }

  it("logout-all forgets every push registration of the account", async () => {
    relay = await createRelay(testConfig(), { push: recordingPush().push });
    const phone = await register("a@example.test", "phone");
    const tablet = await login("a@example.test", "tablet");
    expect((await putDevice(phone.accessToken, "phone", "fcm-phone")).statusCode).toBe(204);
    expect((await putDevice(tablet.accessToken, "tablet", "fcm-tablet")).statusCode).toBe(204);

    expect((await post("/v1/auth/logout-all", {}, phone.accessToken)).statusCode).toBe(204);
    expect(await devicesOf(phone.user.id)).toEqual([]);
  });

  it("a session revoked for refresh-token reuse loses its push registration", async () => {
    relay = await createRelay(testConfig({ refreshReuseGraceS: 0 }), { push: recordingPush().push });
    const phone = await register("a@example.test", "phone");
    const tablet = await login("a@example.test", "tablet");
    await putDevice(phone.accessToken, "phone", "fcm-phone");
    await putDevice(tablet.accessToken, "tablet", "fcm-tablet");

    // The tablet's refresh token leaked: it is used twice (no retry grace here).
    expect((await post("/v1/auth/refresh", { refreshToken: tablet.refreshToken })).statusCode).toBe(200);
    expect((await post("/v1/auth/refresh", { refreshToken: tablet.refreshToken })).json().error.code).toBe("session_revoked");
    expect(await devicesOf(phone.user.id)).toEqual(["phone"]);
  });

  it("pushes only to installs that still have a session, and forgets the rest", async () => {
    const { push, sent } = recordingPush();
    relay = await createRelay(testConfig({ refreshTtlS: 2 }), { push });
    const sender = await register("s@example.test", "s-phone");
    const recipient = await register("r@example.test", "r-phone");
    const tablet = await login("r@example.test", "r-tablet");
    await putDevice(recipient.accessToken, "r-phone", "fcm-r-phone");
    await putDevice(tablet.accessToken, "r-tablet", "fcm-r-tablet");

    await sendToRoom(sender, recipient);
    expect(sent.at(-1)?.map((d) => d.deviceId).sort()).toEqual(["r-phone", "r-tablet"]);

    // The tablet keeps its session alive with a refresh; the phone's session (2 s) expires.
    await sleep(1_200);
    expect((await post("/v1/auth/refresh", { refreshToken: tablet.refreshToken })).statusCode).toBe(200);
    await sleep(1_000);

    await sendToRoom(sender, recipient);
    expect(sent.at(-1)?.map((d) => d.deviceId)).toEqual(["r-tablet"]);
    expect(await devicesOf(recipient.user.id)).toEqual(["r-tablet"]);
  });

  it("a device that signed out can't register for pushes again with its old access token", async () => {
    relay = await createRelay(testConfig(), { push: recordingPush().push });
    const phone = await register("a@example.test", "phone");
    expect((await post("/v1/auth/logout", {}, phone.accessToken)).statusCode).toBe(204);
    const again = await putDevice(phone.accessToken, "phone", "fcm-phone");
    expect(again.statusCode).toBe(401);
    expect(await devicesOf(phone.user.id)).toEqual([]);
  });

  it("anonymous mode (no sessions) still pushes to registered installs", async () => {
    const { push, sent } = recordingPush();
    relay = await createRelay(testConfig({ authRequired: false }), { push });
    await relay.stores.devices.upsertDevice({ userId: "bob", deviceId: "legacy", provider: "fcm", token: "t" }, undefined, 0);
    await sendToRoom({ user: { id: "alice" } }, { user: { id: "bob" } });
    expect(sent.at(-1)?.map((d) => d.userId)).toEqual(["bob"]);
  });
});

describe("TRUST_PROXY", () => {
  const req = (remoteAddress: string, xff?: string) =>
    ({ headers: xff ? { "x-forwarded-for": xff } : {}, socket: { remoteAddress } }) as never;

  it("parses hop counts, address lists and the old booleans", () => {
    expect(parseTrustProxy(undefined)).toBe(false);
    expect(parseTrustProxy("false")).toBe(false);
    expect(parseTrustProxy("0")).toBe(false);
    expect(parseTrustProxy("true")).toBe(true);
    expect(parseTrustProxy("2")).toBe(2);
    expect(parseTrustProxy(" 10.0.0.0/8 , ::1 ")).toEqual(["10.0.0.0/8", "::1"]);
    expect(() => trustFunction(["not-an-ip"])).toThrow(/TRUST_PROXY/);
    expect(() => trustFunction(["10.0.0.0/33"])).toThrow(/TRUST_PROXY/);
  });

  it("matches proxy addresses and ranges, also as IPv4-mapped IPv6", () => {
    const trust = trustFunction(["10.0.0.0/8", "fd00::/8", "127.0.0.1"]);
    expect(trust("10.9.8.7", 0)).toBe(true);
    expect(trust("::ffff:10.9.8.7", 0)).toBe(true);
    expect(trust("fd12::1", 0)).toBe(true);
    expect(trust("127.0.0.1", 0)).toBe(true);
    expect(trust("11.0.0.1", 0)).toBe(false);
    expect(trust("garbage", 0)).toBe(false);
  });

  it("takes the client address the trusted proxy saw, not what the client wrote", () => {
    const oneHop = trustFunction(1);
    // The client sent "X-Forwarded-For: 1.1.1.1"; the proxy appended the real address.
    expect(forwardedFor(req("10.0.0.5", "1.1.1.1, 203.0.113.7"), oneHop).client).toBe("203.0.113.7");
    expect(forwardedFor(req("10.0.0.5"), oneHop).client).toBe("10.0.0.5");
    // Not from the proxy: the header is ignored.
    const byAddress = trustFunction(["10.0.0.0/8"]);
    expect(forwardedFor(req("198.51.100.1", "1.1.1.1"), byAddress)).toEqual({ client: "198.51.100.1", trustedHops: 0 });
    expect(forwardedFor(req("10.0.0.5", "1.1.1.1, 10.0.0.9"), byAddress).client).toBe("1.1.1.1");
    expect(forwardedFor(req("10.0.0.5", "1.1.1.1"), trustFunction(false)).client).toBe("10.0.0.5");
  });

  it("keeps the login limit when a client rotates a fake X-Forwarded-For", async () => {
    const relay = await createRelay(testConfig({ trustProxy: 1 }), { push: recordingPush().push });
    try {
      const codes: number[] = [];
      for (let i = 0; i < 8; i++) {
        const res = await relay.app.inject({
          method: "POST",
          url: "/v1/auth/login",
          payload: { email: "a@example.test", password: `wrong-${i}`, deviceId: "d" },
          headers: { "x-forwarded-for": `10.0.${i}.1, 203.0.113.7` },
        });
        codes.push(res.statusCode);
      }
      expect(codes.slice(0, 5)).toEqual([401, 401, 401, 401, 401]);
      expect(codes.slice(5)).toEqual([429, 429, 429]);
    } finally {
      await relay.close();
    }
  });
});

describe("WebSocket ?access_token=", () => {
  let relay: Relay | undefined;
  afterEach(async () => {
    await relay?.close();
    relay = undefined;
  });

  async function upgradeStatus(config: Config, headers: Record<string, string> = {}) {
    relay = await createRelay(config, { push: recordingPush().push });
    const registered = await relay.app.inject({
      method: "POST",
      url: "/v1/auth/register",
      payload: { email: "a@example.test", password: "correct horse", displayName: "A", deviceId: "d" },
      headers,
    });
    const { accessToken } = registered.json();
    await relay.app.listen({ port: 0, host: "127.0.0.1" });
    const { port } = relay.app.server.address() as { port: number };
    return new Promise<number>((resolve) => {
      const ws = new WebSocket(`ws://127.0.0.1:${port}/ws?access_token=${encodeURIComponent(accessToken)}`, { headers });
      ws.on("unexpected-response", (_req, res) => resolve(res.statusCode ?? 0));
      ws.on("open", () => {
        resolve(101);
        ws.close();
      });
      ws.on("error", () => {});
    });
  }

  it("works in development", async () => {
    expect(await upgradeStatus(testConfig())).toBe(101);
  });

  it("is refused in production, where the token must come in the header", async () => {
    const production = testConfig({ production: true, jwtSecret: "t".repeat(32), trustProxy: 1 });
    expect(await upgradeStatus(production, { "x-forwarded-proto": "https" })).toBe(401);
  });
});
