import { tryImport } from "./optional.js";

/** The slice of ioredis this server uses. Everything stateful goes through Lua (EVAL), so each step is atomic. */
export interface RedisLike {
  eval(script: string, numKeys: number, ...args: (string | number)[]): Promise<unknown>;
  ping(): Promise<string>;
  quit(): Promise<unknown>;
}

interface RedisCtor {
  new (url: string, options: Record<string, unknown>): RedisLike & { connect(): Promise<void>; disconnect(): void };
}

/**
 * A connected client when REDIS_URL is set, `ioredis` is installed and the server answers; otherwise null, and the
 * caller uses the in-memory stand-ins (single process only). Production treats a configured-but-broken Redis as fatal.
 */
export async function connectRedis(url: string | undefined, production: boolean): Promise<RedisLike | null> {
  if (!url) return null;
  const mod = await tryImport<{ default?: RedisCtor; Redis?: RedisCtor }>("ioredis");
  const Redis = mod?.default ?? mod?.Redis;
  if (!Redis) {
    if (production) throw new Error("REDIS_URL is set but the 'ioredis' package is not installed");
    console.warn("REDIS_URL is set but 'ioredis' is not installed; using in-memory sessions/limits/sequences");
    return null;
  }
  const client = new Redis(url, { lazyConnect: true, maxRetriesPerRequest: 2, enableOfflineQueue: false });
  try {
    await client.connect();
    await client.ping();
    return client;
  } catch (e) {
    client.disconnect();
    if (production) throw e;
    console.warn(`Redis unreachable (${(e as Error).message}); using in-memory sessions/limits/sequences`);
    return null;
  }
}
