import { afterAll, describe, expect, it } from "vitest";
import { MemoryIdempotencyStore, RedisIdempotencyStore, type IdempotencyStore } from "../src/auth/idempotency.js";
import { MemorySessionStore, RedisSessionStore, type SessionStore } from "../src/auth/sessions.js";
import { connectRedis, type RedisLike } from "../src/infra/redis.js";
import { MemoryRateLimiter, RedisRateLimiter, type RateLimiter } from "../src/ratelimit/index.js";
import { MemorySeq, RedisSeq, type SeqService } from "../src/seq/index.js";

/**
 * The same contract tests against the in-memory fallbacks and, when REDIS_URL is set (e.g. `docker compose up -d`
 * then `REDIS_URL=redis://localhost:6379 npm test`), against the real Redis Lua scripts.
 */
const redis: RedisLike | null = process.env.REDIS_URL ? await connectRedis(process.env.REDIS_URL, true) : null;
afterAll(async () => {
  await redis?.quit();
});
const unique = () => Math.random().toString(36).slice(2);

const sessionImpls: [string, (now?: () => number) => SessionStore][] = [["memory", (now) => new MemorySessionStore(now)]];
if (redis) sessionImpls.push(["redis", (now) => new RedisSessionStore(redis, now)]);

describe.each(sessionImpls)("SessionStore (%s)", (_name, make) => {
  it("lists each user's signed-in devices, leaving out revoked and expired sessions", async () => {
    let now = Date.now();
    const store = make(() => now);
    const u = unique();
    await store.create({ sid: `a-${u}`, userId: `u-${u}`, deviceId: "phone" }, `ha-${u}`, 60);
    await store.create({ sid: `b-${u}`, userId: `u-${u}`, deviceId: "tablet" }, `hb-${u}`, 60);
    await store.create({ sid: `c-${u}`, userId: `v-${u}`, deviceId: "laptop" }, `hc-${u}`, 1);

    const before = await store.activeDeviceIds([`u-${u}`, `v-${u}`, `nobody-${u}`]);
    expect([...before.get(`u-${u}`)!].sort()).toEqual(["phone", "tablet"]);
    expect([...before.get(`v-${u}`)!]).toEqual(["laptop"]);
    expect(before.get(`nobody-${u}`)!.size).toBe(0);

    await store.revoke(`a-${u}`);
    now += 2_000; // the laptop's 1 s session is over (the memory store; Redis expires it on its own clock)
    const after = await store.activeDeviceIds([`u-${u}`]);
    expect([...after.get(`u-${u}`)!]).toEqual(["tablet"]);
    expect((await store.activeDeviceIds([])).size).toBe(0);
  });

  it("rotates once, then detects reuse and kills the family", async () => {
    const store = make();
    const u = unique();
    await store.create({ sid: `s-${u}`, userId: `u-${u}`, deviceId: "d" }, `h1-${u}`, 60);
    expect(await store.rotate(`h1-${u}`, `h2-${u}`, 60)).toMatchObject({ status: "ok", session: { sid: `s-${u}` } });
    expect(await store.isActive(`s-${u}`)).toBe(true);
    expect((await store.rotate(`h1-${u}`, `h3-${u}`, 60)).status).toBe("reused");
    expect(await store.isActive(`s-${u}`)).toBe(false);
    expect((await store.rotate(`h2-${u}`, `h4-${u}`, 60)).status).toBe("invalid");
  });

  it("revokes one session or all of a user's sessions, and stores the new token version", async () => {
    const store = make();
    const u = unique();
    await store.create({ sid: `a-${u}`, userId: `u-${u}`, deviceId: "phone" }, `ha-${u}`, 60);
    await store.create({ sid: `b-${u}`, userId: `u-${u}`, deviceId: "tablet" }, `hb-${u}`, 60);
    await store.create({ sid: `c-${u}`, userId: `u-${u}`, deviceId: "laptop" }, `hc-${u}`, 60);

    expect(await store.revoke(`a-${u}`)).toMatchObject({ userId: `u-${u}`, deviceId: "phone" });
    expect((await store.rotate(`ha-${u}`, `x-${u}`, 60)).status).toBe("invalid");

    expect((await store.revokeAll(`u-${u}`, 7)).sort()).toEqual([`b-${u}`, `c-${u}`]);
    expect(await store.getVersion(`u-${u}`)).toBe(7);
    expect((await store.rotate(`hb-${u}`, `y-${u}`, 60)).status).toBe("invalid");
  });

  it("lets only one of two concurrent rotations of the same token win", async () => {
    const store = make();
    const u = unique();
    await store.create({ sid: `s-${u}`, userId: `u-${u}`, deviceId: "d" }, `h-${u}`, 60);
    const results = await Promise.all([store.rotate(`h-${u}`, `n1-${u}`, 60), store.rotate(`h-${u}`, `n2-${u}`, 60)]);
    expect(results.filter((r) => r.status === "ok")).toHaveLength(1);
  });
  describe("retry grace", () => {
    const GRACE = 60_000;
    let clock = 1_000_000;
    const setup = async () => {
      clock = 1_000_000;
      const store = make(() => clock);
      const u = unique();
      await store.create({ sid: `s-${u}`, userId: `u-${u}`, deviceId: "d" }, `h1-${u}`, 3600);
      await store.rotate(`h1-${u}`, `h2-${u}`, 3600, GRACE); // h2's response is "lost"
      return { store, u };
    };

    it("accepts the just-rotated token again while its successor is unused, and retires the successor", async () => {
      const { store, u } = await setup();
      clock += 5_000;
      expect((await store.rotate(`h1-${u}`, `h3-${u}`, 3600, GRACE)).status).toBe("ok");
      expect((await store.rotate(`h3-${u}`, `h4-${u}`, 3600, GRACE)).status).toBe("ok");
      // The retired successor never gets grace: showing it is reuse, and ends the session.
      expect((await store.rotate(`h2-${u}`, `h5-${u}`, 3600, GRACE)).status).toBe("reused");
      expect(await store.isActive(`s-${u}`)).toBe(false);
    });

    it("survives several lost responses in a row", async () => {
      const { store, u } = await setup();
      expect((await store.rotate(`h1-${u}`, `h3-${u}`, 3600, GRACE)).status).toBe("ok");
      expect((await store.rotate(`h1-${u}`, `h4-${u}`, 3600, GRACE)).status).toBe("ok");
      expect((await store.rotate(`h4-${u}`, `h5-${u}`, 3600, GRACE)).status).toBe("ok");
    });

    it("is reuse once the successor was used", async () => {
      const { store, u } = await setup();
      await store.rotate(`h2-${u}`, `h3-${u}`, 3600, GRACE);
      expect((await store.rotate(`h1-${u}`, `h4-${u}`, 3600, GRACE)).status).toBe("reused");
      expect(await store.isActive(`s-${u}`)).toBe(false);
    });

    it("is reuse after the grace period, counted from the first rotation", async () => {
      const { store, u } = await setup();
      clock += 30_000;
      expect((await store.rotate(`h1-${u}`, `h3-${u}`, 3600, GRACE)).status).toBe("ok");
      clock += 31_000; // 61 s after the first rotation: retries don't stretch the window
      expect((await store.rotate(`h1-${u}`, `h4-${u}`, 3600, GRACE)).status).toBe("reused");
    });

    it("is off with a grace of 0", async () => {
      const { store, u } = await setup();
      expect((await store.rotate(`h1-${u}`, `h3-${u}`, 3600, 0)).status).toBe("reused");
    });
  });

  it("revokes only the sessions on one device", async () => {
    const store = make();
    const u = unique();
    await store.create({ sid: `a-${u}`, userId: `u-${u}`, deviceId: "phone" }, `ha-${u}`, 60);
    await store.create({ sid: `b-${u}`, userId: `u-${u}`, deviceId: "phone" }, `hb-${u}`, 60);
    await store.create({ sid: `c-${u}`, userId: `u-${u}`, deviceId: "tablet" }, `hc-${u}`, 60);
    await store.create({ sid: `d-${u}`, userId: `other-${u}`, deviceId: "phone" }, `hd-${u}`, 60);

    expect((await store.revokeDevice(`u-${u}`, "phone")).sort()).toEqual([`a-${u}`, `b-${u}`]);
    expect(await store.isActive(`a-${u}`)).toBe(false);
    expect(await store.isActive(`c-${u}`)).toBe(true);
    expect(await store.isActive(`d-${u}`)).toBe(true);
    expect(await store.revokeDevice(`u-${u}`, "phone")).toEqual([]);
    expect((await store.revokeAll(`u-${u}`, 1)).sort()).toEqual([`c-${u}`]);
  });
});

const idempotencyImpls: [string, () => IdempotencyStore][] = [["memory", () => new MemoryIdempotencyStore()]];
if (redis) idempotencyImpls.push(["redis", () => new RedisIdempotencyStore(redis)]);

describe.each(idempotencyImpls)("IdempotencyStore (%s)", (_name, make) => {
  it("gives a key to one claimer, reports pending then done, and forgets a released key", async () => {
    const store = make();
    const key = `k-${unique()}`;
    const claims = await Promise.all([store.claim(key, "fp", 60), store.claim(key, "fp", 60)]);
    expect(claims.filter((c) => c === null)).toHaveLength(1);
    expect(claims.find((c) => c !== null)).toEqual({ state: "pending", fingerprint: "fp" });

    await store.complete(key, "fp", "user-1", 60);
    expect(await store.claim(key, "fp", 60)).toEqual({ state: "done", fingerprint: "fp", userId: "user-1" });

    await store.release(key);
    expect(await store.claim(key, "fp", 60)).toBeNull();
  });
});

const limiterImpls: [string, (now: () => number) => RateLimiter][] = [["memory", (now) => new MemoryRateLimiter(now)]];
if (redis) limiterImpls.push(["redis", (now) => new RedisRateLimiter(redis, now)]);

describe.each(limiterImpls)("RateLimiter (%s)", (_name, make) => {
  it("allows [limit] hits per sliding window and says when to retry", async () => {
    let clock = 1_000_000;
    const limiter = make(() => clock);
    const key = `k-${unique()}`;
    for (let i = 0; i < 3; i++) expect((await limiter.hit(key, 3, 1_000)).allowed).toBe(true);
    clock += 400;
    const denied = await limiter.hit(key, 3, 1_000);
    expect(denied).toEqual({ allowed: false, retryAfterMs: 600 });
    clock += 601;
    expect((await limiter.hit(key, 3, 1_000)).allowed).toBe(true);
  });
});

const seqImpls: [string, (floor: (r: string) => Promise<number>) => SeqService][] = [
  ["memory", (floor) => new MemorySeq(floor)],
];
if (redis) seqImpls.push(["redis", (floor) => new RedisSeq(redis, floor)]);

describe.each(seqImpls)("SeqService (%s)", (_name, make) => {
  it("starts above the database's last value and stays unique under concurrency", async () => {
    const room = `room-${unique()}`;
    const seq = make(async () => 41);
    const values = await Promise.all(Array.from({ length: 50 }, () => seq.next(room)));
    expect(new Set(values).size).toBe(50);
    expect(Math.min(...values)).toBe(42);
    expect(Math.max(...values)).toBe(91);
  });

  it("reseeds upwards only", async () => {
    const room = `room-${unique()}`;
    const seq = make(async () => 0);
    await seq.next(room); // 1
    await seq.reseed(room, 10);
    expect(await seq.next(room)).toBe(11);
    await seq.reseed(room, 5);
    expect(await seq.next(room)).toBe(12);
  });
});
