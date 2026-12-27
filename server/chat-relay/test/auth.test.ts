import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { loadConfig, type Config } from "../src/config.js";
import { createRelay, type Relay } from "../src/server.js";

/** The whole server on its local fallbacks: SQLite in memory, in-memory sessions/limits/seq, mock JWTs. */
const testConfig = (overrides: Partial<Config> = {}): Config => ({
  ...loadConfig({}),
  dbPath: ":memory:",
  scryptCost: 1 << 10, // fast hashes in tests
  yelpApiKey: "yelp-test-key",
  ...overrides,
});

const nopush = { send: async () => [] };

describe("auth API (fallback mode)", () => {
  let relay: Relay;

  beforeEach(async () => {
    relay = await createRelay(testConfig(), { push: nopush });
  });
  afterEach(async () => {
    await relay.close();
  });

  const post = (url: string, payload: object, token?: string) =>
    relay.app.inject({
      method: "POST",
      url,
      payload,
      headers: token ? { authorization: `Bearer ${token}` } : {},
    });
  const register = (email = "Sam@Example.com", displayName = "Sam") =>
    post("/v1/auth/register", { email, password: "correct horse", displayName, deviceId: "dev-1" });

  it("reports its modes", async () => {
    expect(relay.modes).toMatchObject({ db: "sqlite", redis: "memory", jwt: "mock" });
    const ready = await relay.app.inject({ method: "GET", url: "/readyz" });
    expect(ready.json()).toMatchObject({ ok: true, db: "sqlite" });
  });

  it("registers, returning tokens, the user and the Yelp key", async () => {
    const res = await register();
    expect(res.statusCode).toBe(201);
    const body = res.json();
    expect(body.user).toMatchObject({ email: "sam@example.com", displayName: "Sam" });
    expect(body.accessToken).toMatch(/^mock\./);
    expect(body.refreshToken.length).toBeGreaterThan(30);
    expect(body.yelp).toMatchObject({ apiKey: "yelp-test-key" });
    expect(body.accessExpiresAt).toBeGreaterThan(Date.now());
  });

  it("rejects a taken email (case-insensitively) and invalid input", async () => {
    await register();
    expect((await register("sam@EXAMPLE.com")).json().error.code).toBe("email_taken");
    const short = await post("/v1/auth/register", { email: "a@b.co", password: "short", displayName: "A", deviceId: "d" });
    expect(short.statusCode).toBe(400);
    const badEmail = await post("/v1/auth/register", { email: "nope", password: "long enough", displayName: "A", deviceId: "d" });
    expect(badEmail.json().error.code).toBe("invalid_email");
  });

  it("logs in with the right password only, with one answer for wrong password and unknown email", async () => {
    await register();
    const ok = await post("/v1/auth/login", { email: "sam@example.com", password: "correct horse", deviceId: "dev-2" });
    expect(ok.statusCode).toBe(200);
    expect(ok.json().user.displayName).toBe("Sam");

    const wrong = await post("/v1/auth/login", { email: "sam@example.com", password: "wrong pass", deviceId: "d" });
    const unknown = await post("/v1/auth/login", { email: "who@example.com", password: "wrong pass", deviceId: "d" });
    expect([wrong.statusCode, unknown.statusCode]).toEqual([401, 401]);
    expect(wrong.json()).toEqual(unknown.json());
  });

  it("guards /v1/me with the access token and renames the user", async () => {
    const { accessToken } = (await register()).json();
    expect((await relay.app.inject({ method: "GET", url: "/v1/me" })).statusCode).toBe(401);
    const me = await relay.app.inject({ method: "GET", url: "/v1/me", headers: { authorization: `Bearer ${accessToken}` } });
    expect(me.json().displayName).toBe("Sam");
    const renamed = await relay.app.inject({
      method: "PATCH",
      url: "/v1/me",
      payload: { displayName: "  Samuel  " },
      headers: { authorization: `Bearer ${accessToken}` },
    });
    expect(renamed.json().displayName).toBe("Samuel");
  });

  it("rotates refresh tokens, and revokes the session when an old one is reused after its successor was used", async () => {
    const first = (await register()).json();
    const second = await post("/v1/auth/refresh", { refreshToken: first.refreshToken });
    expect(second.statusCode).toBe(200);
    const rotated = second.json();
    expect(rotated.refreshToken).not.toBe(first.refreshToken);
    // The client used the new token, so it clearly received it.
    const third = (await post("/v1/auth/refresh", { refreshToken: rotated.refreshToken })).json();

    // The first token again: theft is assumed, the whole session ends...
    const reuse = await post("/v1/auth/refresh", { refreshToken: first.refreshToken });
    expect(reuse.json().error.code).toBe("session_revoked");
    // ...so the newest token stops working too.
    const after = await post("/v1/auth/refresh", { refreshToken: third.refreshToken });
    expect(after.json().error.code).toBe("invalid_refresh_token");
  });

  it("treats a refresh retried after a lost response as a retry, not as theft", async () => {
    const first = (await register()).json();
    const lost = (await post("/v1/auth/refresh", { refreshToken: first.refreshToken })).json(); // never reached the app

    const retry = await post("/v1/auth/refresh", { refreshToken: first.refreshToken });
    expect(retry.statusCode).toBe(200);
    const kept = retry.json();
    expect((await post("/v1/auth/refresh", { refreshToken: kept.refreshToken })).statusCode).toBe(200);
    // The pair from the lost response is retired: showing it later counts as reuse.
    expect((await post("/v1/auth/refresh", { refreshToken: lost.refreshToken })).json().error.code).toBe("session_revoked");
  });

  it("can turn the refresh grace off", async () => {
    await relay.close();
    relay = await createRelay(testConfig({ refreshReuseGraceS: 0 }), { push: nopush });
    const first = (await register()).json();
    await post("/v1/auth/refresh", { refreshToken: first.refreshToken });
    expect((await post("/v1/auth/refresh", { refreshToken: first.refreshToken })).json().error.code).toBe("session_revoked");
  });

  it("keeps one session per device: signing in again replaces it", async () => {
    const first = (await register()).json();
    const login = (email = "sam@example.com", deviceId = "dev-1") =>
      post("/v1/auth/login", { email, password: "correct horse", deviceId });
    const again = (await login()).json(); // e.g. a login retried after a lost response
    const tablet = (await login("sam@example.com", "dev-2")).json();

    expect((await post("/v1/auth/refresh", { refreshToken: first.refreshToken })).json().error.code).toBe(
      "invalid_refresh_token"
    );
    expect((await post("/v1/auth/refresh", { refreshToken: again.refreshToken })).statusCode).toBe(200);
    expect((await post("/v1/auth/refresh", { refreshToken: tablet.refreshToken })).statusCode).toBe(200);
  });

  describe("register with an Idempotency-Key", () => {
    const body = { email: "sam@example.com", password: "correct horse", displayName: "Sam", deviceId: "dev-1" };
    const registerWithKey = (key: string, payload: object = body) =>
      relay.app.inject({ method: "POST", url: "/v1/auth/register", payload, headers: { "idempotency-key": key } });

    it("answers a retry after a lost 201 with the same account, leaving one session", async () => {
      const lost = (await registerWithKey("key-0001")).json();
      const retry = await registerWithKey("key-0001");

      expect(retry.statusCode).toBe(201);
      expect(retry.json().user.id).toBe(lost.user.id);
      // The first attempt's session was replaced, not left as an orphan.
      expect((await post("/v1/auth/refresh", { refreshToken: lost.refreshToken })).json().error.code).toBe(
        "invalid_refresh_token"
      );
      expect((await post("/v1/auth/refresh", { refreshToken: retry.json().refreshToken })).statusCode).toBe(200);
    });

    it("still says email_taken for a new submission (a new key) or no key", async () => {
      await registerWithKey("key-0001");
      expect((await registerWithKey("key-0002")).json().error.code).toBe("email_taken");
      expect((await register()).json().error.code).toBe("email_taken");
    });

    it("rejects the same key with a different request, or without the password", async () => {
      await registerWithKey("key-0001");
      const otherName = await registerWithKey("key-0001", { ...body, displayName: "Someone" });
      expect(otherName.statusCode).toBe(422);
      expect(otherName.json().error.code).toBe("idempotency_key_reused");
      const wrongPassword = await registerWithKey("key-0001", { ...body, password: "not the password" });
      expect(wrongPassword.json().error.code).toBe("idempotency_key_reused");
    });

    it("forgets a key whose request failed, so its retry runs again", async () => {
      await relay.app.inject({ method: "POST", url: "/v1/auth/register", payload: body }); // takes the email, no key
      const failed = await registerWithKey("key-0003", { ...body, email: "SAM@example.com" });
      expect(failed.json().error.code).toBe("email_taken");
      // Released: the retry runs again (and fails the same way) instead of waiting on a request that is gone.
      expect((await registerWithKey("key-0003", { ...body, email: "SAM@example.com" })).json().error.code).toBe("email_taken");
    });

    it("answers a double submission sent at once: one creates the account, the other says in progress", async () => {
      const payload = { ...body, email: "new@example.com" };
      const results = await Promise.all([registerWithKey("key-0004", payload), registerWithKey("key-0004", payload)]);
      expect(results.map((r) => r.statusCode).sort()).toEqual([201, 409]);
      expect(results.find((r) => r.statusCode === 409)!.json().error.code).toBe("request_in_progress");
      // Once it finished, retrying gets the account.
      expect((await registerWithKey("key-0004", payload)).statusCode).toBe(201);
    });

    it("rejects a malformed key", async () => {
      const res = await registerWithKey("no spaces!");
      expect(res.statusCode).toBe(400);
      expect(res.json().error.code).toBe("invalid_idempotency_key");
    });
  });

  it("logout ends this device's session only", async () => {
    const phone = (await register()).json();
    const tablet = (
      await post("/v1/auth/login", { email: "sam@example.com", password: "correct horse", deviceId: "dev-2" })
    ).json();
    expect((await post("/v1/auth/logout", {}, phone.accessToken)).statusCode).toBe(204);
    expect((await post("/v1/auth/refresh", { refreshToken: phone.refreshToken })).statusCode).toBe(401);
    expect((await post("/v1/auth/refresh", { refreshToken: tablet.refreshToken })).statusCode).toBe(200);
  });

  it("logout-all ends every session and invalidates access tokens already issued", async () => {
    const phone = (await register()).json();
    const tablet = (
      await post("/v1/auth/login", { email: "sam@example.com", password: "correct horse", deviceId: "dev-2" })
    ).json();
    expect((await post("/v1/auth/logout-all", {}, phone.accessToken)).statusCode).toBe(204);

    const me = await relay.app.inject({ method: "GET", url: "/v1/me", headers: { authorization: `Bearer ${tablet.accessToken}` } });
    expect(me.json().error.code).toBe("token_revoked");
    expect((await post("/v1/auth/refresh", { refreshToken: tablet.refreshToken })).statusCode).toBe(401);

    // Signing in again works, with the new token version.
    const again = await post("/v1/auth/login", { email: "sam@example.com", password: "correct horse", deviceId: "dev-1" });
    const meAgain = await relay.app.inject({
      method: "GET",
      url: "/v1/me",
      headers: { authorization: `Bearer ${again.json().accessToken}` },
    });
    expect(meAgain.statusCode).toBe(200);
  });

  describe("room membership over REST", () => {
    const membership = (method: "PUT" | "DELETE", roomId: string, token?: string, payload?: object) =>
      relay.app.inject({
        method,
        url: `/v1/rooms/${encodeURIComponent(roomId)}/membership`,
        ...(payload ? { payload } : {}),
        headers: token ? { authorization: `Bearer ${token}` } : {},
      });

    it("joins and leaves, idempotently, creating the room on first join", async () => {
      const { accessToken, user } = (await register()).json();

      for (let i = 0; i < 2; i++) {
        const put = await membership("PUT", "book club", accessToken, { roomName: "Book Club" });
        expect(put.statusCode).toBe(200);
        expect(put.json()).toEqual({ room: { roomId: "book club", roomName: "Book Club" } });
      }
      expect(await relay.stores.isMember(user.id, "book club")).toBe(true);

      for (let i = 0; i < 2; i++) expect((await membership("DELETE", "book club", accessToken)).statusCode).toBe(204);
      expect(await relay.stores.isMember(user.id, "book club")).toBe(false);
    });

    it("needs a signed-in user and a name that matches the id", async () => {
      const { accessToken } = (await register()).json();
      expect((await membership("PUT", "hiking", undefined, { roomName: "Hiking" })).statusCode).toBe(401);
      expect((await membership("DELETE", "hiking")).statusCode).toBe(401);
      const mismatch = await membership("PUT", "hiking", accessToken, { roomName: "Books" });
      expect(mismatch.statusCode).toBe(400);
      expect(mismatch.json().error.code).toBe("invalid_room");
      expect((await membership("PUT", "hiking", accessToken, {})).statusCode).toBe(400);
    });

    it("rate-limits membership changes per user", async () => {
      const { accessToken } = (await register()).json();
      const codes: number[] = [];
      for (let i = 0; i < 31; i++) codes.push((await membership("DELETE", "hiking", accessToken)).statusCode);
      expect(codes.slice(0, 30).every((c) => c === 204)).toBe(true);
      expect(codes[30]).toBe(429);
    });
  });

  it("registers and removes push devices", async () => {
    const { accessToken, user } = (await register()).json();
    const put = await relay.app.inject({
      method: "PUT",
      url: "/v1/devices/dev-1",
      payload: { provider: "fcm", token: "fcm-token", appVersion: "1.0" },
      headers: { authorization: `Bearer ${accessToken}` },
    });
    expect(put.statusCode).toBe(204);
    const bad = await relay.app.inject({
      method: "PUT",
      url: "/v1/devices/dev-1",
      payload: { provider: "apns", token: "t" },
      headers: { authorization: `Bearer ${accessToken}` },
    });
    expect(bad.statusCode).toBe(400);
    const del = await relay.app.inject({
      method: "DELETE",
      url: "/v1/devices/dev-1",
      headers: { authorization: `Bearer ${accessToken}` },
    });
    expect(del.statusCode).toBe(204);
    expect(user.id).toMatch(/^[0-9a-f-]{36}$/);
  });

  it("rate-limits logins per IP and email with 429 and Retry-After", async () => {
    await register();
    const codes: number[] = [];
    for (let i = 0; i < 6; i++) {
      codes.push((await post("/v1/auth/login", { email: "sam@example.com", password: "nope nope", deviceId: "d" })).statusCode);
    }
    expect(codes).toEqual([401, 401, 401, 401, 401, 429]);
    const limited = await post("/v1/auth/login", { email: "sam@example.com", password: "nope nope", deviceId: "d" });
    expect(Number(limited.headers["retry-after"])).toBeGreaterThan(0);
    expect(limited.json().error.code).toBe("rate_limited");
  });

  it("answers unknown routes and bad JSON with the shared error shape", async () => {
    expect((await relay.app.inject({ method: "GET", url: "/nope" })).json().error.code).toBe("not_found");
    const bad = await relay.app.inject({
      method: "POST",
      url: "/v1/auth/login",
      payload: "{",
      headers: { "content-type": "application/json" },
    });
    expect(bad.statusCode).toBe(400);
    expect(bad.json().error.code).toBe("bad_request");
  });
});

describe("startup guards", () => {
  it("refuses mock tokens in production", async () => {
    // trustProxy: past the TLS check (see tls.test.ts), to the token one.
    await expect(createRelay(testConfig({ production: true, trustProxy: true }), { push: nopush })).rejects.toThrow(/mock tokens/);
  });

  it("uses real signed JWTs when a secret is set", async () => {
    const relay = await createRelay(testConfig({ jwtSecret: "x".repeat(32) }), { push: nopush });
    try {
      expect(relay.modes.jwt).toBe("jose");
      const res = await relay.app.inject({
        method: "POST",
        url: "/v1/auth/register",
        payload: { email: "a@b.co", password: "long enough", displayName: "A", deviceId: "d" },
      });
      const { accessToken } = res.json();
      expect(accessToken.split(".")).toHaveLength(3);
      expect(accessToken.startsWith("mock.")).toBe(false);
      // A forged mock token is not accepted by the real verifier.
      const forged = "mock." + Buffer.from(JSON.stringify({ sub: res.json().user.id, sid: "s", ver: 0, exp: 9e9 })).toString("base64url") + ".unsigned";
      const me = await relay.app.inject({ method: "GET", url: "/v1/me", headers: { authorization: `Bearer ${forged}` } });
      expect(me.statusCode).toBe(401);
    } finally {
      await relay.close();
    }
  });
});
