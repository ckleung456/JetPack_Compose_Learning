import { LATENCY_BUCKETS, type Metrics } from "./metrics.js";
import { tryImport } from "./optional.js";

/** The slice of ioredis this server uses. Everything stateful goes through Lua (EVAL), so each step is atomic. */
export interface RedisLike {
  eval(script: string, numKeys: number, ...args: (string | number)[]): Promise<unknown>;
  ping(): Promise<string>;
  quit(): Promise<unknown>;
}

/**
 * A full client: also any command by name (streams, PUBLISH), connection events, and a second connection of its own.
 * Subscribing and blocking reads need one: a subscribed connection runs nothing else, and a blocking read holds its
 * connection until it returns.
 */
export interface RedisClient extends RedisLike {
  call(command: string, ...args: (string | number)[]): Promise<unknown>;
  /** A new connection with the same options; connect it with [connectDuplicate]. */
  duplicate(): RedisConnection;
  on(event: "ready" | "close" | "error", listener: (...args: unknown[]) => void): unknown;
  /** ioredis's connection state: "ready" when commands go through. */
  readonly status?: string;
}

/** A connection made by [RedisClient.duplicate]. */
export interface RedisConnection extends RedisClient {
  connect(): Promise<void>;
  disconnect(reconnect?: boolean): void;
  subscribe(...channels: string[]): Promise<unknown>;
  on(event: "message", listener: (channel: string, message: string) => void): unknown;
  on(event: "ready" | "close" | "error", listener: (...args: unknown[]) => void): unknown;
}

/** Reconnect delays: exponential from RETRY_BASE_MS, capped at RETRY_CAP_MS, with full jitter. */
export const RETRY_BASE_MS = 100;
export const RETRY_CAP_MS = 3_000;

/**
 * The wait before reconnect attempt [attempt] (1, 2, ...): a random time between 0 and min(cap, base * 2^(attempt-1)).
 * Exponential, so a long outage costs a few attempts a minute; random over the whole range ("full jitter"), so the
 * connections of every instance don't retry in step after Redis comes back.
 */
export function retryDelay(attempt: number, random: () => number = Math.random): number {
  const ceiling = Math.min(RETRY_CAP_MS, RETRY_BASE_MS * 2 ** Math.max(0, Math.min(attempt - 1, 20)));
  return Math.floor(random() * ceiling);
}

/**
 * Whether an error means "this connection is to the wrong server": after a failover the old primary becomes a
 * replica and refuses writes with READONLY, while the connection itself stays up. 1 = reconnect (which reaches the
 * new primary); the failed command still fails, and its caller's own retry goes to the new one.
 */
export function reconnectOnError(error: Error): 1 | false {
  return error.message.startsWith("READONLY") ? 1 : false;
}

/** Options for every connection (duplicate() copies them, so the subscriber and the stream reader get them too). */
export const REDIS_OPTIONS = {
  lazyConnect: true,
  maxRetriesPerRequest: 2,
  enableOfflineQueue: false,
  retryStrategy: (attempt: number) => retryDelay(attempt),
  reconnectOnError,
};

/** A primary found through Redis Sentinel (see Config.redisSentinel). */
export interface SentinelTarget {
  sentinels: { host: string; port: number }[];
  /** The primary's name in the sentinels' configuration. */
  name: string;
  /** For the data nodes (primary and replicas). */
  password?: string;
  /** For the sentinels themselves, if they want one. */
  sentinelPassword?: string;
}

/**
 * The ioredis options for [target] (a URL goes to the constructor on its own). With Sentinel, ioredis asks the
 * sentinels for the current primary on every (re)connect, and with `failoverDetector` it also listens to them for a
 * failover and moves at once, rather than when the old primary stops answering. Asking the sentinels gets the same
 * jittered backoff as the nodes.
 */
export function connectionOptions(target: string | SentinelTarget): Record<string, unknown> {
  if (typeof target === "string") return { ...REDIS_OPTIONS };
  return {
    ...REDIS_OPTIONS,
    sentinels: target.sentinels,
    name: target.name,
    role: "master",
    password: target.password,
    sentinelPassword: target.sentinelPassword,
    sentinelRetryStrategy: (attempt: number) => retryDelay(attempt),
    failoverDetector: true,
  };
}

/** Where a client connects, for logs: never the URL (it may hold a password). */
export function describeTarget(target: string | SentinelTarget): string {
  if (typeof target !== "string") return `sentinel "${target.name}" via ${target.sentinels.length} sentinel(s)`;
  try {
    const url = new URL(target);
    return `${url.protocol}//${url.hostname}:${url.port || 6379}`;
  } catch {
    return "redis";
  }
}

interface RedisCtor {
  new (url: string, options: Record<string, unknown>): RedisConnection;
  new (options: Record<string, unknown>): RedisConnection;
}

/**
 * A connected client when Redis is configured (a URL, or sentinels), `ioredis` is installed and the server answers;
 * otherwise null, and the caller uses the in-memory stand-ins (single process only). Production treats a
 * configured-but-broken Redis as fatal.
 */
export async function connectRedis(target: string | SentinelTarget | undefined, production: boolean): Promise<RedisClient | null> {
  if (!target) return null;
  const mod = await tryImport<{ default?: RedisCtor; Redis?: RedisCtor }>("ioredis");
  const Redis = mod?.default ?? mod?.Redis;
  if (!Redis) {
    if (production) throw new Error("REDIS_URL is set but the 'ioredis' package is not installed");
    console.warn("REDIS_URL is set but 'ioredis' is not installed; using in-memory sessions/limits/sequences");
    return null;
  }
  const options = connectionOptions(target);
  const client = typeof target === "string" ? new Redis(target, options) : new Redis(options);
  try {
    await client.connect();
    await client.ping();
    // ioredis emits "error" on every failed reconnect; without a listener Node treats it as uncaught.
    client.on("error", (e) => console.warn(`redis: ${(e as Error).message}`));
    return client;
  } catch (e) {
    client.disconnect();
    if (production) throw e;
    console.warn(`Redis unreachable at ${describeTarget(target)} (${(e as Error).message}); using in-memory sessions/limits/sequences`);
    return null;
  }
}

/**
 * Closes [client]: QUIT when it is connected, else (it is reconnecting, as during a failover or an outage, and QUIT
 * can't be sent since commands don't queue) drops it, which also stops its reconnect attempts.
 */
export async function closeRedis(client: RedisClient): Promise<void> {
  try {
    await client.quit();
  } catch {
    (client as Partial<RedisConnection>).disconnect?.(false);
  }
}

/**
 * Opens a second connection to the same server ([RedisClient.duplicate]), for subscribing or blocking reads. It
 * reconnects by itself (ioredis also subscribes again to what it was subscribed to).
 */
export async function connectDuplicate(client: RedisClient, name: string): Promise<RedisConnection> {
  const conn = client.duplicate();
  conn.on("error", (e) => console.warn(`redis (${name}): ${(e as Error).message}`));
  await conn.connect();
  return conn;
}

/**
 * [client], with each command it runs timed into [metrics]: `relay_redis_command_seconds{command}` (EVAL for the Lua
 * scripts, else the command's name) and `relay_redis_command_errors_total{command, error}`, plus `relay_redis_up` (1
 * while the main connection is ready). [error] is Redis's error code (BUSYGROUP, READONLY, NOSCRIPT...) or
 * "connection", so an expected reply (an XGROUP CREATE that finds the group, at every start) reads apart from a fault. The connections it duplicates (subscriber, stream reader) aren't timed: a blocking
 * read's time is how long it waited, not how slow Redis was.
 */
/** A Redis reply error starts with its code in capitals ("READONLY You can't write..."); anything else is the link. */
export function errorCode(e: unknown): string {
  const match = /^([A-Z][A-Z_]+)\b/.exec((e as Error)?.message ?? "");
  return match && match[1] !== "ERR" ? match[1] : match ? "ERR" : "connection";
}

export function timedRedis(client: RedisClient, metrics: Metrics): RedisClient {
  const seconds = metrics.histogram("relay_redis_command_seconds", "Time of a Redis command, from this process.", LATENCY_BUCKETS);
  const errors = metrics.counter("relay_redis_command_errors_total", "Redis commands that failed.");
  metrics.gaugeFn("relay_redis_up", "1 while the main Redis connection is ready, else 0.", () => (client.status === "ready" ? 1 : 0));
  const timed =
    (run: (...args: any[]) => Promise<unknown>, name: (args: unknown[]) => string) =>
    async (...args: unknown[]) => {
      const command = name(args);
      const start = process.hrtime.bigint();
      try {
        return await run(...args);
      } catch (e) {
        errors.inc({ command, error: errorCode(e) });
        throw e;
      } finally {
        seconds.observe(Number(process.hrtime.bigint() - start) / 1e9, { command });
      }
    };
  const evalTimed = timed((...a) => client.eval(...(a as [string, number, ...(string | number)[]])), () => "EVAL");
  const callTimed = timed((...a) => client.call(...(a as [string, ...(string | number)[]])), (a) => String(a[0]).toUpperCase());
  const pingTimed = timed(() => client.ping(), () => "PING");
  return new Proxy(client, {
    get(target, prop) {
      if (prop === "eval") return evalTimed;
      if (prop === "call") return callTimed;
      if (prop === "ping") return pingTimed;
      const value = Reflect.get(target, prop, target);
      return typeof value === "function" ? value.bind(target) : value;
    },
  });
}
