import { randomUUID } from "node:crypto";
import type { RedisLike } from "../infra/redis.js";

export interface RateDecision {
  allowed: boolean;
  /** When not allowed: how long until the oldest hit leaves the window. */
  retryAfterMs: number;
}

/** Sliding-window limiter: at most [limit] hits per [windowMs] for one key (an IP, a user, a room...). */
export interface RateLimiter {
  readonly kind: "redis" | "memory";
  hit(key: string, limit: number, windowMs: number): Promise<RateDecision>;
  /**
   * Whether one more hit would be allowed, without recording one. For limits that count only some outcomes (failed
   * logins): check first with peek, then hit only when the outcome counts.
   */
  peek(key: string, limit: number, windowMs: number): Promise<RateDecision>;
}

/**
 * One sorted set per key, scored by time: drop hits older than the window, count, and record this hit only if under
 * the limit. All in one script, so concurrent requests from several server instances can't overshoot.
 * KEYS[1] = rl:{key}; ARGV = now, window, limit, unique member
 */
const SLIDING_WINDOW = `
local now = tonumber(ARGV[1])
local window = tonumber(ARGV[2])
redis.call('ZREMRANGEBYSCORE', KEYS[1], 0, now - window)
if redis.call('ZCARD', KEYS[1]) < tonumber(ARGV[3]) then
  redis.call('ZADD', KEYS[1], now, ARGV[4])
  redis.call('PEXPIRE', KEYS[1], window)
  return {1, 0}
end
local oldest = redis.call('ZRANGE', KEYS[1], 0, 0, 'WITHSCORES')
return {0, tonumber(oldest[2]) + window - now}
`;

/** KEYS[1] = rl:{key}; ARGV = now, window, limit. The same window as above, without recording a hit. */
const PEEK = `
local now = tonumber(ARGV[1])
local window = tonumber(ARGV[2])
redis.call('ZREMRANGEBYSCORE', KEYS[1], 0, now - window)
if redis.call('ZCARD', KEYS[1]) < tonumber(ARGV[3]) then
  return {1, 0}
end
local oldest = redis.call('ZRANGE', KEYS[1], 0, 0, 'WITHSCORES')
return {0, tonumber(oldest[2]) + window - now}
`;

export class RedisRateLimiter implements RateLimiter {
  readonly kind = "redis" as const;

  constructor(private readonly redis: RedisLike, private readonly now: () => number = Date.now) {}

  async hit(key: string, limit: number, windowMs: number): Promise<RateDecision> {
    const [allowed, retry] = (await this.redis.eval(
      SLIDING_WINDOW,
      1,
      `rl:${key}`,
      this.now(),
      windowMs,
      limit,
      randomUUID()
    )) as [number, number];
    return { allowed: allowed === 1, retryAfterMs: Math.max(0, Number(retry)) };
  }

  async peek(key: string, limit: number, windowMs: number): Promise<RateDecision> {
    const [allowed, retry] = (await this.redis.eval(PEEK, 1, `rl:${key}`, this.now(), windowMs, limit)) as [number, number];
    return { allowed: allowed === 1, retryAfterMs: Math.max(0, Number(retry)) };
  }
}

/** DEMO FALLBACK when Redis isn't configured: the same sliding window per process (limits aren't shared). */
export class MemoryRateLimiter implements RateLimiter {
  readonly kind = "memory" as const;
  /** Each key's hits, with its own window, so a sweep keeps a 15-minute or 1-hour count for its whole window. */
  private hits = new Map<string, { times: number[]; windowMs: number }>();
  private sweeps = 0;

  constructor(
    private readonly now: () => number = Date.now,
    private readonly sweepEvery = 10_000,
  ) {}

  async hit(key: string, limit: number, windowMs: number): Promise<RateDecision> {
    const now = this.now();
    if (++this.sweeps % this.sweepEvery === 0) this.sweep(now);
    const recent = this.recent(key, now, windowMs);
    if (recent.length < limit) {
      recent.push(now);
      this.hits.set(key, { times: recent, windowMs });
      return { allowed: true, retryAfterMs: 0 };
    }
    this.hits.set(key, { times: recent, windowMs });
    return { allowed: false, retryAfterMs: recent[0] + windowMs - now };
  }

  async peek(key: string, limit: number, windowMs: number): Promise<RateDecision> {
    const now = this.now();
    const recent = this.recent(key, now, windowMs);
    return recent.length < limit
      ? { allowed: true, retryAfterMs: 0 }
      : { allowed: false, retryAfterMs: recent[0] + windowMs - now };
  }

  /** How many keys are kept, for tests. */
  get size() {
    return this.hits.size;
  }

  private recent(key: string, now: number, windowMs: number): number[] {
    return (this.hits.get(key)?.times ?? []).filter((t) => t > now - windowMs);
  }

  /** Forgets keys idle for their own window now and then, so memory doesn't grow with every IP ever seen. */
  private sweep(now: number) {
    for (const [key, { times, windowMs }] of this.hits) {
      if ((times.at(-1) ?? 0) <= now - windowMs) this.hits.delete(key);
    }
  }
}

/** The limits, in one place. */
export const LIMITS_RATE = {
  /** Every REST request, per client IP. */
  ipPerMinute: 60,
  /** Login attempts per IP + email, and per IP overall. */
  loginPerMinute: 5,
  loginPerIpPerMinute: 20,
  /**
   * Wrong passwords per account, from any IP (login, password change, account deletion). Only failures count, so
   * the owner signing in doesn't use it up. Someone can lock an account for the window by guessing on purpose:
   * the usual price of stopping guessing spread over many addresses.
   */
  passwordFailuresPerAccount: 5,
  passwordFailureWindowMs: 15 * 60_000,
  registerPerMinute: 3,
  refreshPerMinute: 10,
  /** New WebSocket connections per IP. */
  connectsPerMinute: 30,
  /** Chat messages per user, and per room, per 10 seconds. */
  sendsPerUser: 20,
  sendsPerRoom: 200,
  sendWindowMs: 10_000,
  /** Joins and leaves over REST (background retries), per user. */
  membershipPerMinute: 30,
  /**
   * New rooms per user per hour, whichever way they are made (create, join, send, hello, REST join). Joining a room
   * that exists is free. Rooms are public and never deleted, so this is what keeps the directory from being flooded.
   */
  roomCreatesPerHour: 20,
} as const;
