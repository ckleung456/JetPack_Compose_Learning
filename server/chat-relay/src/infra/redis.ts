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

interface RedisCtor {
  new (url: string, options: Record<string, unknown>): RedisConnection;
}

/**
 * A connected client when REDIS_URL is set, `ioredis` is installed and the server answers; otherwise null, and the
 * caller uses the in-memory stand-ins (single process only). Production treats a configured-but-broken Redis as fatal.
 */
export async function connectRedis(url: string | undefined, production: boolean): Promise<RedisClient | null> {
  if (!url) return null;
  const mod = await tryImport<{ default?: RedisCtor; Redis?: RedisCtor }>("ioredis");
  const Redis = mod?.default ?? mod?.Redis;
  if (!Redis) {
    if (production) throw new Error("REDIS_URL is set but the 'ioredis' package is not installed");
    console.warn("REDIS_URL is set but 'ioredis' is not installed; using in-memory sessions/limits/sequences");
    return null;
  }
  const client = new Redis(url, REDIS_OPTIONS);
  try {
    await client.connect();
    await client.ping();
    // ioredis emits "error" on every failed reconnect; without a listener Node treats it as uncaught.
    client.on("error", (e) => console.warn(`redis: ${(e as Error).message}`));
    return client;
  } catch (e) {
    client.disconnect();
    if (production) throw e;
    console.warn(`Redis unreachable (${(e as Error).message}); using in-memory sessions/limits/sequences`);
    return null;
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
