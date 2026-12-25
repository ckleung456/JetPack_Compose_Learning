import type { RedisLike } from "../infra/redis.js";

/**
 * Per-room message sequence numbers: 1, 2, 3... strictly increasing and atomic across server instances. Clients
 * order messages and sync by them. Numbers can skip (a message that failed to store keeps its number), so they show
 * order, not a count.
 *
 * The counter lives in Redis (INCR is atomic); the database keeps each message's seq and the room's last_seq, which
 * is the floor a lost counter is reseeded from.
 */
export interface SeqService {
  readonly kind: "redis" | "memory";
  next(roomId: string): Promise<number>;
  /** Moves the counter up to at least [floor]: after a conflict showed the database is ahead of it. */
  reseed(roomId: string, floor: number): Promise<void>;
}

/** Reads the room's highest persisted seq. */
export type SeqFloor = (roomId: string) => Promise<number>;

/**
 * KEYS[1] = seq:{room}; ARGV[1] = floor (optional).
 * With no floor: INCR if the counter exists, else -1 (the caller fetches the floor from the DB and calls again).
 * With a floor: create the counter at the floor if missing (NX, so a concurrent seeder doesn't move it back), INCR.
 */
const NEXT = `
if redis.call('EXISTS', KEYS[1]) == 1 then return redis.call('INCR', KEYS[1]) end
if ARGV[1] == nil then return -1 end
redis.call('SET', KEYS[1], ARGV[1], 'NX')
return redis.call('INCR', KEYS[1])
`;

// KEYS[1] = seq:{room}; ARGV[1] = floor. Never moves the counter backwards.
const RESEED = `
local cur = tonumber(redis.call('GET', KEYS[1]) or '0')
if cur < tonumber(ARGV[1]) then redis.call('SET', KEYS[1], ARGV[1]) end
return 1
`;

export class RedisSeq implements SeqService {
  readonly kind = "redis" as const;

  constructor(private readonly redis: RedisLike, private readonly floor: SeqFloor) {}

  async next(roomId: string): Promise<number> {
    const key = `seq:${roomId}`;
    const n = Number(await this.redis.eval(NEXT, 1, key));
    if (n > 0) return n;
    // Cold counter (new room, or Redis was flushed): seed it from the database so it never goes backwards.
    return Number(await this.redis.eval(NEXT, 1, key, await this.floor(roomId)));
  }

  async reseed(roomId: string, floor: number): Promise<void> {
    await this.redis.eval(RESEED, 1, `seq:${roomId}`, floor);
  }
}

/**
 * DEMO FALLBACK when Redis isn't configured: counters in a Map, seeded from the database on first use. Correct for one
 * process (JS runs one callback at a time, and the seed is re-checked after the await); not shared across instances.
 */
export class MemorySeq implements SeqService {
  readonly kind = "memory" as const;
  private counters = new Map<string, number>();

  constructor(private readonly floor: SeqFloor) {}

  async next(roomId: string): Promise<number> {
    if (!this.counters.has(roomId)) {
      const floor = await this.floor(roomId);
      if (!this.counters.has(roomId)) this.counters.set(roomId, floor);
    }
    const n = this.counters.get(roomId)! + 1;
    this.counters.set(roomId, n);
    return n;
  }

  async reseed(roomId: string, floor: number): Promise<void> {
    this.counters.set(roomId, Math.max(this.counters.get(roomId) ?? 0, floor));
  }

  /** Test hook: simulates losing the counters (like a Redis flush). */
  forget(): void {
    this.counters.clear();
  }
}
