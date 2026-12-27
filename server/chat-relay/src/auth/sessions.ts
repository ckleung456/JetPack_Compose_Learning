import type { RedisLike } from "../infra/redis.js";

/** One signed-in device: a refresh-token family. Rotating the refresh token keeps the sid. */
export interface Session {
  sid: string;
  userId: string;
  deviceId: string;
}

export type RotateResult =
  | { status: "ok"; session: Session }
  /** A refresh token that was already rotated came back: it leaked, so the whole session was revoked. */
  | { status: "reused"; session: Session }
  | { status: "invalid" };

/**
 * Server-side state behind refresh tokens. Refresh tokens are opaque random strings; only their SHA-256 hash
 * ([hash] arguments) is stored, so a dump of this store can't be replayed.
 */
export interface SessionStore {
  readonly kind: "redis" | "memory";
  create(session: Session, refreshHash: string, ttlS: number): Promise<void>;
  /**
   * Atomically swaps [oldHash] for [newHash], detecting reuse of an already-rotated token.
   *
   * Grace for retries: a refresh whose response was lost (network drop, app killed before saving it) comes back with
   * the token that was just rotated. Within [graceMs] of that rotation, and only while its successor is still unused
   * (the session's current token), it is treated as a retry: the unused successor is retired and [newHash] becomes
   * current. Any other reuse revokes the session. A retired successor is marked so that presenting it later always
   * revokes (no grace), so a thief and the real client can't take turns without being noticed. 0 disables the grace.
   */
  rotate(oldHash: string, newHash: string, ttlS: number, graceMs?: number): Promise<RotateResult>;
  isActive(sid: string): Promise<boolean>;
  revoke(sid: string): Promise<Session | undefined>;
  /**
   * Revokes the user's sessions on [deviceId], so signing in again from a device replaces its session instead of
   * adding one (login and register retries leave nothing behind). Returns the revoked sids.
   */
  revokeDevice(userId: string, deviceId: string): Promise<string[]>;
  /** Revokes every session of the user and stores [newVersion] as their token version. Returns the revoked sids. */
  revokeAll(userId: string, newVersion: number): Promise<string[]>;
  /**
   * For each of [userIds], the device ids it has a live session on. A push registration counts only while its device
   * is in this set: a device signed out by logout-all, by refresh-token reuse or by its session expiring is left out.
   */
  activeDeviceIds(userIds: string[]): Promise<Map<string, Set<string>>>;
  /** The user's cached token version, or null when unknown (then the database is asked and the value cached). */
  getVersion(userId: string): Promise<number | null>;
  setVersion(userId: string, version: number): Promise<void>;
}

/*
 * Redis layout (all keys expire with the refresh TTL, so abandoned sessions clean themselves up):
 *
 *   rt:{hash}      HASH  uid, sid, deviceId, rotated(0|1)   one per refresh token; rotated ones stay as tombstones,
 *                        [rotatedAt, successor]            with when and by what they were rotated (retry grace)
 *   sess:{sid}     HASH  uid, deviceId, current(hash)        the family; "current" is the only usable refresh token
 *   usess:{uid}    SET   sid...                              a user's sessions, for "sign out everywhere"
 *   uver:{uid}     STRING token version                     checked against the access token's "ver" claim
 *
 * Every multi-key change is one Lua script, so concurrent refreshes can't both win and a revoke can't interleave with
 * a rotation. The scripts build keys from values they read (sess:{sid} from rt:{hash}), which is fine for a single
 * Redis or a primary/replica pair; on Redis Cluster put the user id in a hash tag ({uid}) on every key instead.
 */

const CREATE = `
redis.call('HSET', KEYS[1], 'uid', ARGV[1], 'sid', ARGV[2], 'deviceId', ARGV[3], 'rotated', '0')
redis.call('EXPIRE', KEYS[1], ARGV[4])
redis.call('HSET', KEYS[2], 'uid', ARGV[1], 'deviceId', ARGV[3], 'current', ARGV[5])
redis.call('EXPIRE', KEYS[2], ARGV[4])
redis.call('SADD', KEYS[3], ARGV[2])
redis.call('EXPIRE', KEYS[3], ARGV[4])
return 1
`;

// KEYS[1] = rt:{old}; ARGV = oldHash, newHash, ttl, nowMs, graceMs
// rt:{hash} also gets rotatedAt and successor when it is rotated (see SessionStore.rotate for the grace rule).
const ROTATE = `
local rt = redis.call('HMGET', KEYS[1], 'uid', 'sid', 'deviceId', 'rotated', 'rotatedAt', 'successor')
local uid, sid, deviceId, rotated, rotatedAt, successor = rt[1], rt[2], rt[3], rt[4], rt[5], rt[6]
if not uid then return {'invalid'} end
local sessKey = 'sess:' .. sid
local cur = redis.call('HGET', sessKey, 'current')
local now = tonumber(ARGV[4])
local ttl = tonumber(ARGV[3])
if rotated == '1' then
  local grace = tonumber(ARGV[5])
  local recent = grace > 0 and rotatedAt and (now - tonumber(rotatedAt)) <= grace
  if not (recent and successor and cur == successor) then
    -- Reuse of a rotated token: someone else has a copy. Revoke the family; both holders must sign in again.
    if cur then redis.call('DEL', 'rt:' .. cur) end
    redis.call('DEL', sessKey)
    redis.call('SREM', 'usess:' .. uid, sid)
    return {'reused', sid, uid, deviceId}
  end
  -- A retry: the client never kept the successor. Retire it with no grace of its own, so whoever shows it later is
  -- treated as reuse. The original rotatedAt stays, so retries don't stretch the window.
  redis.call('HSET', 'rt:' .. successor, 'rotated', '1')
  redis.call('HDEL', 'rt:' .. successor, 'rotatedAt', 'successor')
  redis.call('HSET', KEYS[1], 'successor', ARGV[2])
else
  if cur ~= ARGV[1] then return {'invalid'} end
  redis.call('HSET', KEYS[1], 'rotated', '1', 'rotatedAt', now, 'successor', ARGV[2])
end
redis.call('HSET', 'rt:' .. ARGV[2], 'uid', uid, 'sid', sid, 'deviceId', deviceId, 'rotated', '0')
redis.call('EXPIRE', 'rt:' .. ARGV[2], ttl)
redis.call('HSET', sessKey, 'current', ARGV[2])
redis.call('EXPIRE', sessKey, ttl)
redis.call('EXPIRE', 'usess:' .. uid, ttl)
return {'ok', sid, uid, deviceId}
`;

// KEYS[1] = sess:{sid}; ARGV[1] = sid
const REVOKE = `
local s = redis.call('HMGET', KEYS[1], 'uid', 'deviceId', 'current')
if not s[1] then return false end
if s[3] then redis.call('DEL', 'rt:' .. s[3]) end
redis.call('DEL', KEYS[1])
redis.call('SREM', 'usess:' .. s[1], ARGV[1])
return {s[1], s[2]}
`;

// KEYS[1] = usess:{uid}; ARGV[1] = deviceId. Also drops sids whose session already expired.
const REVOKE_DEVICE = `
local revoked = {}
for _, sid in ipairs(redis.call('SMEMBERS', KEYS[1])) do
  local s = redis.call('HMGET', 'sess:' .. sid, 'deviceId', 'current')
  if not s[1] then
    redis.call('SREM', KEYS[1], sid)
  elseif s[1] == ARGV[1] then
    if s[2] then redis.call('DEL', 'rt:' .. s[2]) end
    redis.call('DEL', 'sess:' .. sid)
    redis.call('SREM', KEYS[1], sid)
    table.insert(revoked, sid)
  end
end
return revoked
`;

// KEYS[1] = usess:{uid}, KEYS[2] = uver:{uid}; ARGV[1] = new version, ARGV[2] = ttl for the version key
const REVOKE_ALL = `
local sids = redis.call('SMEMBERS', KEYS[1])
for _, sid in ipairs(sids) do
  local cur = redis.call('HGET', 'sess:' .. sid, 'current')
  if cur then redis.call('DEL', 'rt:' .. cur) end
  redis.call('DEL', 'sess:' .. sid)
end
redis.call('DEL', KEYS[1])
redis.call('SET', KEYS[2], ARGV[1], 'EX', ARGV[2])
return sids
`;

// KEYS = usess:{uid}...; returns, per key, the device ids of the sessions that still exist (expired sids are dropped).
const ACTIVE_DEVICES = `
local out = {}
for i, key in ipairs(KEYS) do
  local devices = {}
  for _, sid in ipairs(redis.call('SMEMBERS', key)) do
    local d = redis.call('HGET', 'sess:' .. sid, 'deviceId')
    if d then table.insert(devices, d) else redis.call('SREM', key, sid) end
  end
  out[i] = devices
end
return out
`;

const GET = `return redis.call('GET', KEYS[1])`;
const SET_EX = `redis.call('SET', KEYS[1], ARGV[1], 'EX', ARGV[2]) return 1`;
const EXISTS = `return redis.call('EXISTS', KEYS[1])`;

/** How long a cached token version lives in Redis; afterwards it is read from the database again. */
const VERSION_TTL_S = 24 * 60 * 60;

export class RedisSessionStore implements SessionStore {
  readonly kind = "redis" as const;

  constructor(
    private readonly redis: RedisLike,
    private readonly now: () => number = Date.now
  ) {}

  async create(s: Session, refreshHash: string, ttlS: number): Promise<void> {
    await this.redis.eval(
      CREATE,
      3,
      `rt:${refreshHash}`,
      `sess:${s.sid}`,
      `usess:${s.userId}`,
      s.userId,
      s.sid,
      s.deviceId,
      ttlS,
      refreshHash
    );
  }

  async rotate(oldHash: string, newHash: string, ttlS: number, graceMs = 0): Promise<RotateResult> {
    const r = (await this.redis.eval(ROTATE, 1, `rt:${oldHash}`, oldHash, newHash, ttlS, this.now(), graceMs)) as string[];
    if (r[0] === "invalid") return { status: "invalid" };
    const session = { sid: r[1], userId: r[2], deviceId: r[3] };
    return r[0] === "ok" ? { status: "ok", session } : { status: "reused", session };
  }

  async isActive(sid: string): Promise<boolean> {
    return Number(await this.redis.eval(EXISTS, 1, `sess:${sid}`)) === 1;
  }

  async revoke(sid: string): Promise<Session | undefined> {
    const r = (await this.redis.eval(REVOKE, 1, `sess:${sid}`, sid)) as string[] | null;
    return r ? { sid, userId: r[0], deviceId: r[1] } : undefined;
  }

  async revokeDevice(userId: string, deviceId: string): Promise<string[]> {
    return ((await this.redis.eval(REVOKE_DEVICE, 1, `usess:${userId}`, deviceId)) as string[] | null) ?? [];
  }

  async revokeAll(userId: string, newVersion: number): Promise<string[]> {
    return (await this.redis.eval(REVOKE_ALL, 2, `usess:${userId}`, `uver:${userId}`, newVersion, VERSION_TTL_S)) as string[];
  }

  async activeDeviceIds(userIds: string[]): Promise<Map<string, Set<string>>> {
    const result = new Map<string, Set<string>>();
    if (userIds.length === 0) return result;
    const keys = userIds.map((id) => `usess:${id}`);
    const lists = ((await this.redis.eval(ACTIVE_DEVICES, keys.length, ...keys)) as string[][] | null) ?? [];
    userIds.forEach((id, i) => result.set(id, new Set(lists[i] ?? [])));
    return result;
  }

  async getVersion(userId: string): Promise<number | null> {
    const v = await this.redis.eval(GET, 1, `uver:${userId}`);
    return v === null || v === undefined ? null : Number(v);
  }

  async setVersion(userId: string, version: number): Promise<void> {
    await this.redis.eval(SET_EX, 1, `uver:${userId}`, version, VERSION_TTL_S);
  }
}

/**
 * DEMO FALLBACK when Redis isn't configured: the same rules with Maps, in this process only. Sessions are lost on
 * restart (everyone signs in again) and can't be shared by several server instances. Every [sweepEvery] writes it
 * drops what Redis would have expired (tokens, sessions, token versions), so a long run doesn't grow without bound.
 */
export class MemorySessionStore implements SessionStore {
  readonly kind = "memory" as const;
  private tokens = new Map<
    string,
    { session: Session; rotated: boolean; expiresAt: number; rotatedAt?: number; successor?: string }
  >();
  private sessions = new Map<string, { session: Session; current: string; expiresAt: number }>();
  private byUser = new Map<string, Set<string>>();
  private versions = new Map<string, { version: number; expiresAt: number }>();
  private writes = 0;

  constructor(
    private readonly now: () => number = Date.now,
    private readonly sweepEvery = 1_000,
  ) {}

  async create(session: Session, refreshHash: string, ttlS: number): Promise<void> {
    this.wrote();
    const expiresAt = this.now() + ttlS * 1000;
    this.tokens.set(refreshHash, { session, rotated: false, expiresAt });
    this.sessions.set(session.sid, { session, current: refreshHash, expiresAt });
    this.userSessions(session.userId).add(session.sid);
  }

  async rotate(oldHash: string, newHash: string, ttlS: number, graceMs = 0): Promise<RotateResult> {
    this.wrote();
    const token = this.live(this.tokens, oldHash);
    if (!token) return { status: "invalid" };
    const { session } = token;
    const family = this.live(this.sessions, session.sid);
    const now = this.now();
    if (token.rotated) {
      const recent = graceMs > 0 && token.rotatedAt !== undefined && now - token.rotatedAt <= graceMs;
      if (!(recent && family && token.successor !== undefined && family.current === token.successor)) {
        await this.revoke(session.sid);
        return { status: "reused", session };
      }
      // A retry: retire the successor the client never kept, with no grace of its own (see SessionStore.rotate).
      const lost = this.tokens.get(token.successor);
      if (lost) {
        lost.rotated = true;
        lost.rotatedAt = undefined;
        lost.successor = undefined;
      }
      token.successor = newHash;
    } else {
      if (!family || family.current !== oldHash) return { status: "invalid" };
      token.rotated = true;
      token.rotatedAt = now;
      token.successor = newHash;
    }
    const expiresAt = now + ttlS * 1000;
    this.tokens.set(newHash, { session, rotated: false, expiresAt });
    family.current = newHash;
    family.expiresAt = expiresAt;
    return { status: "ok", session };
  }

  async isActive(sid: string): Promise<boolean> {
    return !!this.live(this.sessions, sid);
  }

  async revoke(sid: string): Promise<Session | undefined> {
    this.wrote();
    const family = this.sessions.get(sid);
    if (!family) return undefined;
    this.tokens.delete(family.current);
    this.sessions.delete(sid);
    this.byUser.get(family.session.userId)?.delete(sid);
    return family.session;
  }

  async revokeDevice(userId: string, deviceId: string): Promise<string[]> {
    const revoked: string[] = [];
    for (const sid of [...(this.byUser.get(userId) ?? [])]) {
      const family = this.live(this.sessions, sid);
      if (!family) {
        this.byUser.get(userId)?.delete(sid);
      } else if (family.session.deviceId === deviceId) {
        await this.revoke(sid);
        revoked.push(sid);
      }
    }
    return revoked;
  }

  async revokeAll(userId: string, newVersion: number): Promise<string[]> {
    const sids = [...(this.byUser.get(userId) ?? [])];
    for (const sid of sids) await this.revoke(sid);
    this.byUser.delete(userId);
    this.setVersionNow(userId, newVersion);
    return sids;
  }

  async activeDeviceIds(userIds: string[]): Promise<Map<string, Set<string>>> {
    const result = new Map<string, Set<string>>();
    for (const userId of userIds) {
      const devices = new Set<string>();
      for (const sid of this.byUser.get(userId) ?? []) {
        const family = this.live(this.sessions, sid);
        if (family) devices.add(family.session.deviceId);
      }
      result.set(userId, devices);
    }
    return result;
  }

  async getVersion(userId: string): Promise<number | null> {
    return this.live(this.versions, userId)?.version ?? null;
  }

  async setVersion(userId: string, version: number): Promise<void> {
    this.setVersionNow(userId, version);
  }

  /** Like Redis's `uver:` keys, a version expires; an expired one is read again from the user row. */
  private setVersionNow(userId: string, version: number) {
    this.versions.set(userId, { version, expiresAt: this.now() + VERSION_TTL_S * 1000 });
  }

  private wrote() {
    if (++this.writes % this.sweepEvery === 0) this.sweep();
  }

  /**
   * Drops what Redis would have expired: refresh tokens past their expiry (rotated ones are kept until then, for
   * reuse detection), expired sessions, the ids of sessions that are gone, and expired token versions.
   */
  sweep() {
    const now = this.now();
    for (const [hash, token] of this.tokens) if (token.expiresAt <= now) this.tokens.delete(hash);
    for (const [sid, family] of this.sessions) if (family.expiresAt <= now) this.sessions.delete(sid);
    for (const [userId, sids] of this.byUser) {
      for (const sid of sids) if (!this.sessions.has(sid)) sids.delete(sid);
      if (sids.size === 0) this.byUser.delete(userId);
    }
    for (const [userId, v] of this.versions) if (v.expiresAt <= now) this.versions.delete(userId);
  }

  /** How many entries each map holds, for tests. */
  sizes() {
    return {
      tokens: this.tokens.size,
      sessions: this.sessions.size,
      users: this.byUser.size,
      versions: this.versions.size,
    };
  }

  private userSessions(userId: string): Set<string> {
    let set = this.byUser.get(userId);
    if (!set) this.byUser.set(userId, (set = new Set()));
    return set;
  }

  /** The entry if present and unexpired; expired ones are dropped on read (Redis would have expired them). */
  private live<V extends { expiresAt: number }>(map: Map<string, V>, key: string): V | undefined {
    const v = map.get(key);
    if (v && v.expiresAt <= this.now()) {
      map.delete(key);
      return undefined;
    }
    return v;
  }
}
