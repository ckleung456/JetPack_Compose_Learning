import { describe, expect, it } from "vitest";
import { _MockJwtForTests as MockJwt } from "../src/auth/jwt.js";
import { MemorySessionStore } from "../src/auth/sessions.js";
import { TokenService, VERSION_CACHE_MAX } from "../src/auth/tokens.js";
import { MemoryMembers } from "../src/members/index.js";
import { LIMITS_RATE, MemoryRateLimiter } from "../src/ratelimit/index.js";
import type { User, UserStore } from "../src/store/types.js";

/**
 * The in-memory fallbacks (no Redis) drop what Redis would have expired, so a long run doesn't keep growing. A fake
 * clock moves time instead of waiting.
 */

const MINUTE = 60_000;
const DAY = 24 * 60 * MINUTE;

describe("MemorySessionStore cleanup", () => {
  it("drops expired tokens, sessions, user lists and versions, and keeps live ones", async () => {
    let now = 1_000_000;
    const store = new MemorySessionStore(() => now, 1_000_000);
    await store.create({ sid: "short", userId: "u1", deviceId: "phone" }, "h-short", 60);
    await store.create({ sid: "long", userId: "u2", deviceId: "tablet" }, "h-long-1", 3_600);
    await store.rotate("h-long-1", "h-long-2", 3_600);
    await store.setVersion("u1", 3);

    now += 2 * MINUTE; // "short" is over; "long" and its rotated token still have an hour
    store.sweep();
    expect(store.sizes()).toEqual({ tokens: 2, sessions: 1, users: 1, versions: 1 });
    expect(await store.isActive("long")).toBe(true);

    now += DAY; // everything is over, the version too (Redis keeps uver: for a day)
    store.sweep();
    expect(store.sizes()).toEqual({ tokens: 0, sessions: 0, users: 0, versions: 0 });
    expect(await store.getVersion("u1")).toBeNull();
  });

  it("still detects a reused token after a sweep, while the rotated token hasn't expired", async () => {
    let now = 1_000_000;
    const store = new MemorySessionStore(() => now, 1_000_000);
    await store.create({ sid: "s", userId: "u", deviceId: "d" }, "h1", 3_600);
    await store.rotate("h1", "h2", 3_600);

    now += MINUTE;
    store.sweep();

    expect((await store.rotate("h1", "h3", 3_600)).status).toBe("reused");
    expect(await store.isActive("s")).toBe(false);
  });

  it("sweeps on its own every so many writes", async () => {
    let now = 1_000_000;
    const store = new MemorySessionStore(() => now, 10);
    for (let i = 0; i < 9; i++) await store.create({ sid: `s${i}`, userId: `u${i}`, deviceId: "d" }, `h${i}`, 1);
    now += MINUTE;
    expect(store.sizes().sessions).toBe(9);

    await store.create({ sid: "fresh", userId: "fresh", deviceId: "d" }, "h-fresh", 60); // the 10th write

    expect(store.sizes()).toMatchObject({ tokens: 1, sessions: 1, users: 1 });
  });
});

describe("TokenService version cache", () => {
  const user = (id: string, tokenVersion = 0) => ({ id, email: `${id}@example.test`, tokenVersion }) as unknown as User;
  const users = (versions: Map<string, number>) =>
    ({
      findById: async (id: string) => user(id, versions.get(id) ?? 0),
      bumpTokenVersion: async (id: string) => {
        versions.set(id, (versions.get(id) ?? 0) + 1);
        return versions.get(id)!;
      },
    }) as unknown as UserStore;

  it("holds at most its cap, the oldest going first", async () => {
    const tokens = new TokenService(new MockJwt(), new MemorySessionStore(), users(new Map()), {
      accessTtlS: 900,
      refreshTtlS: 3_600,
    });
    for (let i = 0; i <= VERSION_CACHE_MAX + 5; i++) {
      const { accessToken } = await tokens.issue(user(`u${i}`), "d");
      await tokens.verifyAccess(accessToken);
    }
    expect(tokens.versionCacheSize).toBe(VERSION_CACHE_MAX);
  });

  it("drops expired entries, and a token from before sign-out-everywhere is still refused", async () => {
    let now = 1_000_000;
    const versions = new Map<string, number>();
    const tokens = new TokenService(new MockJwt(), new MemorySessionStore(() => now), users(versions), {
      accessTtlS: 900,
      refreshTtlS: 3_600,
      versionCacheMs: 30_000,
      now: () => now,
    });
    for (let i = 0; i < 50; i++) await tokens.verifyAccess((await tokens.issue(user(`other${i}`), "d")).accessToken);
    const { accessToken } = await tokens.issue(user("sam"), "phone");
    await tokens.verifyAccess(accessToken);
    await tokens.revokeAll("sam");
    expect(tokens.versionCacheSize).toBe(51);

    now += MINUTE; // every cached version is stale; enough lookups sweep them
    const fresh = (await tokens.issue(user("sam", versions.get("sam")), "tablet")).accessToken;
    for (let i = 0; i < 1_000; i++) await tokens.verifyAccess(fresh);

    expect(tokens.versionCacheSize).toBe(1); // only sam, looked up again after the sweep
    await expect(tokens.verifyAccess(accessToken)).rejects.toMatchObject({ status: 401, code: "token_revoked" });
  });
});

describe("MemoryRateLimiter cleanup", () => {
  it("keeps a 15-minute wrong-password count through a sweep made by 1-minute traffic", async () => {
    let now = 1_000_000;
    const limiter = new MemoryRateLimiter(() => now, 10);
    const { passwordFailuresPerAccount: limit, passwordFailureWindowMs: window } = LIMITS_RATE;
    for (let i = 0; i < limit; i++) await limiter.hit("pw-fail:sam", limit, window);

    now += 2 * MINUTE;
    for (let i = 0; i < 10; i++) await limiter.hit(`ip:10.0.0.${i}`, 60, MINUTE); // includes a sweep

    expect((await limiter.peek("pw-fail:sam", limit, window)).allowed).toBe(false);
  });

  it("keeps an hour's room-creation count, and forgets keys idle for their whole window", async () => {
    let now = 1_000_000;
    const limiter = new MemoryRateLimiter(() => now, 10);
    for (let i = 0; i < LIMITS_RATE.roomCreatesPerHour; i++) {
      await limiter.hit("rooms:create:sam", LIMITS_RATE.roomCreatesPerHour, 60 * MINUTE);
    }
    await limiter.hit("ip:idle", 60, MINUTE);

    now += 10 * MINUTE;
    for (let i = 0; i < 9; i++) await limiter.hit(`ip:busy${i}`, 60, MINUTE);

    expect(
      (await limiter.peek("rooms:create:sam", LIMITS_RATE.roomCreatesPerHour, 60 * MINUTE)).allowed,
    ).toBe(false);
    expect(limiter.size).toBe(1 + 9); // the idle IP is gone
  });
});

describe("MemoryMembers cleanup", () => {
  it("drops expired rooms on a sweep and keeps live ones", async () => {
    let now = 1_000_000;
    const cache = new MemoryMembers(async (roomId) => [`member-of-${roomId}`], () => now, 5);
    await cache.members("old-1");
    await cache.members("old-2");

    now += 10 * MINUTE; // past the 5-minute cache
    await cache.members("new-1");
    await cache.members("new-2");
    expect(cache.cachedRooms).toBe(4);

    await cache.members("new-1"); // the 5th read sweeps

    expect(cache.cachedRooms).toBe(2);
  });
});
