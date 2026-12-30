import { Metrics, type Counter } from "../infra/metrics.js";
import type { RedisLike } from "../infra/redis.js";

/** One of a user's sockets on another instance. [deviceId] is null until that socket's hello says which install. */
export interface RemoteSocket {
  instanceId: string;
  deviceId: string | null;
}

/**
 * Which instance holds which user's sockets, so a message reaches the sockets on other instances and the push
 * decisions know who is connected anywhere. An instance keeps its own sockets in memory (Hub.online) and only reads
 * the others' from here.
 */
export interface Presence {
  readonly kind: "redis" | "local";
  /** A socket of [userId] on this instance opened, or its hello named its install ([deviceId]). */
  connected(connId: string, userId: string, deviceId: string | null): Promise<void>;
  disconnected(connId: string, userId: string): Promise<void>;
  /** Per user of [userIds], their sockets on live instances other than this one (users with none left out). */
  remote(userIds: string[]): Promise<Map<string, RemoteSocket[]>>;
  /**
   * Whether another instance was live at any time since [sinceMs] (and so may have published to this one). False
   * when this instance is alone: nothing could have been lost in transit, every socket is its own.
   */
  othersLiveSince(sinceMs: number): Promise<boolean>;
  start(): Promise<void>;
  /** Leaves: this instance's sockets stop counting, at once rather than when its heartbeat runs out. */
  stop(): Promise<void>;
}

/** No other instances: what a single process (no Redis) has. */
export class LocalPresence implements Presence {
  readonly kind = "local" as const;
  async connected(): Promise<void> {}
  async disconnected(): Promise<void> {}
  async remote(): Promise<Map<string, RemoteSocket[]>> {
    return new Map();
  }
  async othersLiveSince(): Promise<boolean> {
    return false;
  }
  async start(): Promise<void> {}
  async stop(): Promise<void> {}
}

/*
 * Redis layout:
 *
 *   relay:instances   ZSET   instanceId -> last heartbeat (Redis server time, ms)
 *   presence:{uid}    HASH   "{instanceId}|{connId}" -> deviceId ("" until the hello says)
 *
 * An instance is live while its heartbeat is newer than DEAD_AFTER_MS. The sockets of one that stopped without
 * leaving (a crash) are ignored at once and deleted as they are read. Times come from Redis (TIME), not from each
 * instance's clock, so clock skew between instances can't make one look dead or alive.
 *
 * Redis only caches presence: each instance's own sockets (in its memory) are the truth, and it writes them all again
 * whenever Redis may have lost them. Its heartbeat returns the previous one; when that is missing (Redis restarted
 * empty, or failed over to a replica that didn't have it) or older than DEAD_AFTER_MS (this instance stalled, and the
 * others may have deleted its sockets as dead), the instance rewrites every socket. It also rewrites them every
 * RENEW_MS, which renews the hashes' TTL for sockets that stay open longer than PRESENCE_TTL_MS.
 */
const INSTANCES = "relay:instances";
export const HEARTBEAT_MS = 5_000;
export const DEAD_AFTER_MS = 20_000;
/** A presence hash nobody wrote to for this long expires (a user whose instance died and who never came back). */
const PRESENCE_TTL_MS = 24 * 60 * 60_000;
/** How often an instance writes all its sockets again anyway (renewing the TTL), well within PRESENCE_TTL_MS. */
export const RENEW_MS = 10 * 60_000;
/** Sockets written per EVAL when rewriting: big enough to be quick, small enough not to hold Redis up. */
const REWRITE_BATCH = 500;

const now = `local t = redis.call('TIME'); local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)`;

/** KEYS[1] = relay:instances; ARGV[1] = instanceId. Returns {now, previous heartbeat or -1}. */
const HEARTBEAT = `${now}
local prev = redis.call('ZSCORE', KEYS[1], ARGV[1])
redis.call('ZADD', KEYS[1], now, ARGV[1])
if prev == false then return {now, -1} end
return {now, tonumber(prev)}`;

/** KEYS = presence:{uid}...; ARGV = ttl, then a field and a deviceId per key. */
const REWRITE = `
for i = 1, #KEYS do
  redis.call('HSET', KEYS[i], ARGV[2 * i], ARGV[2 * i + 1])
  redis.call('PEXPIRE', KEYS[i], ARGV[1])
end
return #KEYS`;

/** KEYS[1] = relay:instances; ARGV[1] = this instance, ARGV[2] = since (ms). 1 if another instance beat since then. */
const OTHERS_SINCE = `
for _, id in ipairs(redis.call('ZRANGEBYSCORE', KEYS[1], ARGV[2], '+inf')) do
  if id ~= ARGV[1] then return 1 end
end
return 0`;

/** KEYS[1] = presence:{uid}; ARGV = field, deviceId, ttl. */
const CONNECT = `
redis.call('HSET', KEYS[1], ARGV[1], ARGV[2])
redis.call('PEXPIRE', KEYS[1], ARGV[3])
return 1`;

/**
 * KEYS[1] = relay:instances, KEYS[2..] = presence:{uid}...; ARGV[1] = this instance, ARGV[2] = dead after (ms).
 * Per user: a flat list instanceId, deviceId, instanceId, deviceId... of their sockets on live instances other than
 * this one. Fields of dead instances are deleted; instances dead for 10x as long leave the instance set.
 */
const REMOTE = `${now}
local live = {}
local function isLive(id)
  if live[id] == nil then
    local seen = redis.call('ZSCORE', KEYS[1], id)
    live[id] = seen ~= false and now - tonumber(seen) < tonumber(ARGV[2])
  end
  return live[id]
end
redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now - 10 * tonumber(ARGV[2]))
local out = {}
for i = 2, #KEYS do
  local fields = redis.call('HGETALL', KEYS[i])
  local sockets = {}
  for j = 1, #fields, 2 do
    local instance = string.match(fields[j], '^([^|]*)|')
    if instance == nil or not isLive(instance) then
      redis.call('HDEL', KEYS[i], fields[j])
    elseif instance ~= ARGV[1] then
      table.insert(sockets, instance)
      table.insert(sockets, fields[j + 1])
    end
  end
  out[i - 1] = sockets
end
return out`;

export class RedisPresence implements Presence {
  readonly kind = "redis" as const;
  /** This instance's sockets: to write them again when Redis may have lost them, and to remove them when it leaves. */
  private mine = new Map<string, { userId: string; deviceId: string | null }>();
  private timer?: NodeJS.Timeout;
  /** Redis time of the last full rewrite. */
  private renewedAt = 0;
  private readonly rewrites: Counter;
  private readonly rewritten: Counter;

  constructor(
    private readonly redis: RedisLike,
    private readonly instanceId: string,
    private readonly options: {
      heartbeatMs?: number;
      deadAfterMs?: number;
      renewMs?: number;
      metrics?: Metrics;
      /** The instance set's key (default relay:instances): tests that need to be alone in it use their own. */
      instancesKey?: string;
    } = {}
  ) {
    const metrics = options.metrics ?? new Metrics();
    this.rewrites = metrics.counter("relay_presence_rewrites_total", "Times this instance wrote all its sockets' presence again, by reason: lost (Redis restarted empty), stale (this instance stalled), renew (TTL).");
    this.rewritten = metrics.counter("relay_presence_rewritten_sockets_total", "Sockets written by those rewrites.");
  }

  private get instances() {
    return this.options.instancesKey ?? INSTANCES;
  }

  private get deadAfterMs() {
    return this.options.deadAfterMs ?? DEAD_AFTER_MS;
  }

  private field(connId: string) {
    return `${this.instanceId}|${connId}`;
  }

  async connected(connId: string, userId: string, deviceId: string | null): Promise<void> {
    this.mine.set(connId, { userId, deviceId });
    await this.redis.eval(CONNECT, 1, `presence:${userId}`, this.field(connId), deviceId ?? "", PRESENCE_TTL_MS);
  }

  async disconnected(connId: string, userId: string): Promise<void> {
    this.mine.delete(connId);
    await this.redis.eval("return redis.call('HDEL', KEYS[1], ARGV[1])", 1, `presence:${userId}`, this.field(connId));
  }

  async remote(userIds: string[]): Promise<Map<string, RemoteSocket[]>> {
    const result = new Map<string, RemoteSocket[]>();
    if (userIds.length === 0) return result;
    const keys = userIds.map((id) => `presence:${id}`);
    const lists = (await this.redis.eval(
      REMOTE,
      keys.length + 1,
      this.instances,
      ...keys,
      this.instanceId,
      this.deadAfterMs
    )) as string[][];
    userIds.forEach((userId, i) => {
      const flat = lists[i] ?? [];
      if (flat.length === 0) return;
      const sockets: RemoteSocket[] = [];
      for (let j = 0; j < flat.length; j += 2) sockets.push({ instanceId: flat[j], deviceId: flat[j + 1] || null });
      result.set(userId, sockets);
    });
    return result;
  }

  async start(): Promise<void> {
    await this.heartbeat();
    const every = this.options.heartbeatMs ?? HEARTBEAT_MS;
    if (every > 0) {
      this.timer = setInterval(() => void this.heartbeat().catch((e) => console.warn(`presence heartbeat failed: ${(e as Error).message}`)), every);
      this.timer.unref();
    }
  }

  async othersLiveSince(sinceMs: number): Promise<boolean> {
    // An instance whose last heartbeat is less than DEAD_AFTER_MS before [sinceMs] was still live then.
    const from = Math.floor(sinceMs - this.deadAfterMs);
    return Number(await this.redis.eval(OTHERS_SINCE, 1, this.instances, this.instanceId, from)) === 1;
  }

  /** Marks this instance live; writes all its sockets again if Redis may have lost them, or the TTL is due. */
  async heartbeat(): Promise<void> {
    const [now, prev] = (await this.redis.eval(HEARTBEAT, 1, this.instances, this.instanceId)) as [number, number];
    const lost = prev < 0 || now - prev >= this.deadAfterMs;
    const due = now - this.renewedAt >= (this.options.renewMs ?? RENEW_MS);
    if (!lost && !due) return;
    if (this.mine.size === 0) {
      // Nothing to write (every start lands here: a new instance has no previous heartbeat).
      this.renewedAt = now;
      return;
    }
    if (lost) {
      console.warn(`presence: ${prev < 0 ? "this instance was missing from Redis" : "heartbeat was stale"}; writing ${this.mine.size} sockets again`);
    }
    this.rewrites.inc({ reason: prev < 0 ? "lost" : lost ? "stale" : "renew" });
    this.rewritten.inc(undefined, this.mine.size);
    await this.rewriteAll();
    this.renewedAt = now;
  }

  /**
   * Writes every socket of this instance again. All batches are sent in one go, before any await: Redis runs one
   * connection's commands in order, so a socket that closes meanwhile (its HDEL is sent after) isn't written back.
   */
  private async rewriteAll(): Promise<void> {
    const entries = [...this.mine];
    const batches: Promise<unknown>[] = [];
    for (let i = 0; i < entries.length; i += REWRITE_BATCH) {
      const batch = entries.slice(i, i + REWRITE_BATCH);
      const keys = batch.map(([, s]) => `presence:${s.userId}`);
      const args = batch.flatMap(([connId, s]) => [this.field(connId), s.deviceId ?? ""]);
      batches.push(this.redis.eval(REWRITE, keys.length, ...keys, PRESENCE_TTL_MS, ...args));
    }
    await Promise.all(batches);
  }

  async stop(): Promise<void> {
    clearInterval(this.timer);
    const byUser = [...this.mine].map(([connId, s]) => this.disconnected(connId, s.userId));
    await Promise.allSettled(byUser);
    await this.redis.eval("return redis.call('ZREM', KEYS[1], ARGV[1])", 1, this.instances, this.instanceId);
  }
}
