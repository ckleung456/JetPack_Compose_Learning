import type { RedisLike } from "../infra/redis.js";

/**
 * Who is in a room, cached: every message's fan-out needs it, so it shouldn't cost a database query each time. The
 * database stays the truth; the hub reports membership writes here, and entries expire so a missed update heals.
 */
export interface MemberCache {
  readonly kind: "redis" | "memory";
  members(roomId: string): Promise<string[]>;
  added(userId: string, roomIds: string[]): Promise<void>;
  removed(userId: string, roomIds: string[]): Promise<void>;
}

/** Reads a room's members from the database. */
export type MemberLoader = (roomId: string) => Promise<string[]>;

const TTL_MS = 5 * 60_000;
/** Stored in every cached set, so an empty room is still cached (Redis drops empty sets). */
const SENTINEL = "";

/**
 * KEYS[1] = members:{room}; ARGV = ttl, members... Replaces the set (with the sentinel) and sets its expiry.
 */
const LOAD = `
redis.call('DEL', KEYS[1])
redis.call('SADD', KEYS[1], '')
for i = 2, #ARGV do redis.call('SADD', KEYS[1], ARGV[i]) end
redis.call('PEXPIRE', KEYS[1], ARGV[1])
return 1
`;

/** KEYS[1] = members:{room}; ARGV = op ("add"/"rem"), user. Only changes a set that is cached. */
const UPDATE = `
if redis.call('EXISTS', KEYS[1]) == 0 then return 0 end
if ARGV[1] == 'add' then redis.call('SADD', KEYS[1], ARGV[2]) else redis.call('SREM', KEYS[1], ARGV[2]) end
return 1
`;

/** KEYS[1] = members:{room}. The members, or nil when not cached. */
const READ = `
if redis.call('EXISTS', KEYS[1]) == 0 then return false end
return redis.call('SMEMBERS', KEYS[1])
`;

/** Shared across instances: one set per room, updated in place on join and leave. */
export class RedisMembers implements MemberCache {
  readonly kind = "redis" as const;

  constructor(private readonly redis: RedisLike, private readonly load: MemberLoader) {}

  async members(roomId: string): Promise<string[]> {
    const key = `members:${roomId}`;
    const cached = (await this.redis.eval(READ, 1, key)) as string[] | null;
    if (cached) return cached.filter((m) => m !== SENTINEL);
    const members = await this.load(roomId);
    await this.redis.eval(LOAD, 1, key, TTL_MS, ...members);
    return members;
  }

  async added(userId: string, roomIds: string[]): Promise<void> {
    await Promise.all(roomIds.map((r) => this.redis.eval(UPDATE, 1, `members:${r}`, "add", userId)));
  }

  async removed(userId: string, roomIds: string[]): Promise<void> {
    await Promise.all(roomIds.map((r) => this.redis.eval(UPDATE, 1, `members:${r}`, "rem", userId)));
  }
}

/**
 * DEMO FALLBACK when Redis isn't configured, and correct for one process. A write that lands while a room is being
 * loaded bumps the room's generation, and the stale load is then not cached.
 */
export class MemoryMembers implements MemberCache {
  readonly kind = "memory" as const;
  private rooms = new Map<string, { members: Set<string>; expiresAt: number }>();
  /**
   * Bumped by every write to a room, so a load that raced a write isn't cached. Kept per room (one number each):
   * dropping one safely would need tracking the loads in flight.
   */
  private generations = new Map<string, number>();
  private reads = 0;

  constructor(
    private readonly load: MemberLoader,
    private readonly now: () => number = Date.now,
    private readonly sweepEvery = 1_000,
  ) {}

  async members(roomId: string): Promise<string[]> {
    if (++this.reads % this.sweepEvery === 0) this.sweep();
    const cached = this.rooms.get(roomId);
    if (cached && cached.expiresAt > this.now()) return [...cached.members];
    const generation = this.generations.get(roomId) ?? 0;
    const members = await this.load(roomId);
    if ((this.generations.get(roomId) ?? 0) === generation) {
      this.rooms.set(roomId, { members: new Set(members), expiresAt: this.now() + TTL_MS });
    }
    return members;
  }

  async added(userId: string, roomIds: string[]): Promise<void> {
    for (const r of roomIds) {
      this.bump(r);
      this.rooms.get(r)?.members.add(userId);
    }
  }

  async removed(userId: string, roomIds: string[]): Promise<void> {
    for (const r of roomIds) {
      this.bump(r);
      this.rooms.get(r)?.members.delete(userId);
    }
  }

  /** Drops expired rooms, which would otherwise stay until they are read again. */
  private sweep() {
    const now = this.now();
    for (const [roomId, { expiresAt }] of this.rooms) if (expiresAt <= now) this.rooms.delete(roomId);
  }

  /** How many rooms are cached, for tests. */
  get cachedRooms() {
    return this.rooms.size;
  }

  private bump(roomId: string) {
    this.generations.set(roomId, (this.generations.get(roomId) ?? 0) + 1);
  }
}
