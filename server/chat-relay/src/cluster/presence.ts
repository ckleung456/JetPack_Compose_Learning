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
 */
const INSTANCES = "relay:instances";
export const HEARTBEAT_MS = 5_000;
export const DEAD_AFTER_MS = 20_000;
/** A presence hash nobody wrote to for this long expires (a user whose instance died and who never came back). */
const PRESENCE_TTL_MS = 24 * 60 * 60_000;

const now = `local t = redis.call('TIME'); local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)`;

/** KEYS[1] = relay:instances; ARGV[1] = instanceId. */
const HEARTBEAT = `${now}
redis.call('ZADD', KEYS[1], now, ARGV[1])
return now`;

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
  /** This instance's sockets (connId -> userId), to remove them when it leaves. */
  private mine = new Map<string, string>();
  private timer?: NodeJS.Timeout;

  constructor(
    private readonly redis: RedisLike,
    private readonly instanceId: string,
    private readonly options: { heartbeatMs?: number; deadAfterMs?: number } = {}
  ) {}

  private field(connId: string) {
    return `${this.instanceId}|${connId}`;
  }

  async connected(connId: string, userId: string, deviceId: string | null): Promise<void> {
    this.mine.set(connId, userId);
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
      INSTANCES,
      ...keys,
      this.instanceId,
      this.options.deadAfterMs ?? DEAD_AFTER_MS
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
      this.timer = setInterval(() => void this.heartbeat().catch((e) => console.warn("presence heartbeat failed", e)), every);
      this.timer.unref();
    }
  }

  async heartbeat(): Promise<void> {
    await this.redis.eval(HEARTBEAT, 1, INSTANCES, this.instanceId);
  }

  async stop(): Promise<void> {
    clearInterval(this.timer);
    const byUser = [...this.mine].map(([connId, userId]) => this.disconnected(connId, userId));
    await Promise.allSettled(byUser);
    await this.redis.eval("return redis.call('ZREM', KEYS[1], ARGV[1])", 1, INSTANCES, this.instanceId);
  }
}
