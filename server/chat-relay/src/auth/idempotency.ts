import type { RedisLike } from "../infra/redis.js";

/**
 * What a request with an `Idempotency-Key` left behind. Deliberately not the response: register responses hold tokens,
 * and keeping those in Redis would undo hashing refresh tokens. A replay re-creates the result instead (see the
 * register route).
 */
export type IdempotencyRecord =
  /** The first request with this key is still running. */
  | { state: "pending"; fingerprint: string }
  /** It finished: the account it created. */
  | { state: "done"; fingerprint: string; userId: string };

/**
 * Remembers recent idempotency keys. [fingerprint] is a hash of what the request asked for, so the same key sent with
 * a different request is rejected instead of silently answered with the first one's result.
 */
export interface IdempotencyStore {
  readonly kind: "redis" | "memory";
  /**
   * Claims [key] for a new request. Returns null when the caller got it and should do the work, or the record of the
   * request that already holds it. Atomic: of two concurrent claims, one gets null.
   */
  claim(key: string, fingerprint: string, ttlS: number): Promise<IdempotencyRecord | null>;
  /** Marks the work done, so later replays are answered from [userId]. */
  complete(key: string, fingerprint: string, userId: string, ttlS: number): Promise<void>;
  /** Forgets [key] after the work failed, so a retry runs it again instead of waiting on a request that is gone. */
  release(key: string): Promise<void>;
}

// KEYS[1] = idem:{key}; ARGV = record json, ttl
const CLAIM = `
if redis.call('SET', KEYS[1], ARGV[1], 'NX', 'EX', ARGV[2]) then return false end
return redis.call('GET', KEYS[1])
`;
const SET_EX = `redis.call('SET', KEYS[1], ARGV[1], 'EX', ARGV[2]) return 1`;
const DEL = `return redis.call('DEL', KEYS[1])`;

export class RedisIdempotencyStore implements IdempotencyStore {
  readonly kind = "redis" as const;

  constructor(private readonly redis: RedisLike) {}

  async claim(key: string, fingerprint: string, ttlS: number): Promise<IdempotencyRecord | null> {
    const pending: IdempotencyRecord = { state: "pending", fingerprint };
    const existing = await this.redis.eval(CLAIM, 1, `idem:${key}`, JSON.stringify(pending), ttlS);
    return typeof existing === "string" ? (JSON.parse(existing) as IdempotencyRecord) : null;
  }

  async complete(key: string, fingerprint: string, userId: string, ttlS: number): Promise<void> {
    const done: IdempotencyRecord = { state: "done", fingerprint, userId };
    await this.redis.eval(SET_EX, 1, `idem:${key}`, JSON.stringify(done), ttlS);
  }

  async release(key: string): Promise<void> {
    await this.redis.eval(DEL, 1, `idem:${key}`);
  }
}

/** DEMO FALLBACK when Redis isn't configured: the same rules in this process only, lost on restart. */
export class MemoryIdempotencyStore implements IdempotencyStore {
  readonly kind = "memory" as const;
  private records = new Map<string, { record: IdempotencyRecord; expiresAt: number }>();

  constructor(private readonly now: () => number = Date.now) {}

  async claim(key: string, fingerprint: string, ttlS: number): Promise<IdempotencyRecord | null> {
    if (this.records.size > MAX_BEFORE_SWEEP) this.sweep();
    const existing = this.records.get(key);
    if (existing && existing.expiresAt > this.now()) return existing.record;
    this.records.set(key, { record: { state: "pending", fingerprint }, expiresAt: this.now() + ttlS * 1000 });
    return null;
  }

  async complete(key: string, fingerprint: string, userId: string, ttlS: number): Promise<void> {
    this.records.set(key, { record: { state: "done", fingerprint, userId }, expiresAt: this.now() + ttlS * 1000 });
  }

  async release(key: string): Promise<void> {
    this.records.delete(key);
  }

  /** Drops expired records (Redis would have expired them), so the map can't grow without bound. */
  private sweep() {
    const now = this.now();
    for (const [key, { expiresAt }] of this.records) if (expiresAt <= now) this.records.delete(key);
  }
}

const MAX_BEFORE_SWEEP = 10_000;
