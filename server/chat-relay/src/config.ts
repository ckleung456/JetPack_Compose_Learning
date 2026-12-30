import { parseTrustProxy, type TrustProxy } from "./http/proxy.js";
import type { SentinelTarget } from "./infra/redis.js";

/**
 * Environment configuration. Every external dependency is optional: when its variable is missing (or its npm package
 * isn't installed, or it can't be reached in development) the server falls back to a local stand-in so it still runs
 * on a laptop with nothing but Node. See README "Modes".
 */
export interface Config {
  port: number;
  production: boolean;
  /** SQLite file used when Postgres isn't configured (the original local store). */
  dbPath: string;
  /** postgres://user:pass@host:5432/db — enables the partitioned Postgres store. */
  databaseUrl?: string;
  /** redis://host:6379 — enables Redis sessions, rate limits and per-room sequences. */
  redisUrl?: string;
  /**
   * The same through Redis Sentinel, for a self-hosted primary with replicas and automatic failover: the sentinels
   * say which node is the primary, and every connection follows it to a new one. Instead of [redisUrl], never both.
   */
  redisSentinel?: SentinelTarget;
  /**
   * Prometheus metrics (GET /metrics). With a port, they are served there, on a listener of their own for the
   * cluster's network only, never the public one. Without one, on the main port: open in development, and in
   * production only with [metricsToken].
   */
  metricsPort?: number;
  /** When set, /metrics wants `Authorization: Bearer <token>` (on either port). */
  metricsToken?: string;
  /** HS256 secret, at least 32 bytes. Together with the `jose` package, enables real signed JWTs. */
  jwtSecret?: string;
  jwtIssuer: string;
  accessTtlS: number;
  refreshTtlS: number;
  /** Seconds a just-rotated refresh token still counts as a retry of a lost response (0 = off). See SessionStore. */
  refreshReuseGraceS: number;
  /** Yelp Fusion key handed to signed-in clients for the Business tab (see TokenService). */
  yelpApiKey?: string;
  /**
   * true (default): REST and the WebSocket need a bearer token, and the user id comes from it.
   * false: the original anonymous mode, where `hello.userId` is trusted. For the old peer script and local tests only.
   */
  authRequired: boolean;
  /**
   * Behind a reverse proxy: which proxies to believe about the client IP that rate limits key on (X-Forwarded-For)
   * and whether the client connected over TLS (X-Forwarded-Proto). Their hop count or addresses; `true` (every hop) is
   * for development only. See src/http/proxy.ts.
   */
  trustProxy: TrustProxy;
  /**
   * PEM certificate chain and private key: serve HTTPS (and wss://) from this process. Leave both out behind a reverse
   * proxy that terminates TLS (the usual production setup, with TRUST_PROXY set to the proxy). In production one of the two is
   * required: the server refuses to start on plain HTTP.
   */
  tlsCertPath?: string;
  tlsKeyPath?: string;
  /** Strict-Transport-Security max-age, sent on every response over TLS. 0 = no header. */
  hstsMaxAgeS: number;
  /** scrypt cost (N). 2^15 in production; tests lower it to stay fast. */
  scryptCost: number;
  /** Rooms with more members than this get room_hint frames instead of messages and coalesced notifications. */
  largeRoomMembers: number;
  /** In a large room, offline members get at most one notification per this many ms. */
  pushCoalesceMs: number;
  /**
   * This process's name among the server instances sharing one Redis: the prefix of its id in presence and pub/sub
   * (which also gets a random part per start), and its name as a push consumer. Default: random.
   */
  instanceId?: string;
}

const blankToUndefined = (v: string | undefined) => (v && v.trim() ? v.trim() : undefined);
const int = (v: string | undefined, fallback: number) => {
  const n = Number(v);
  return Number.isFinite(n) && n > 0 ? Math.floor(n) : fallback;
};
/** Like [int], but 0 is a valid value (e.g. to turn a feature off). */
const nonNegativeInt = (v: string | undefined, fallback: number) => {
  if (v === undefined || v.trim() === "") return fallback;
  const n = Number(v);
  return Number.isFinite(n) && n >= 0 ? Math.floor(n) : fallback;
};
const bool = (v: string | undefined, fallback: boolean) =>
  v === undefined || v === "" ? fallback : ["1", "true", "yes", "on"].includes(v.toLowerCase());

/**
 * REDIS_SENTINELS ("host:port,host:port"), REDIS_SENTINEL_NAME (the primary's name in the sentinels, default
 * "mymaster"), REDIS_PASSWORD (the data nodes), REDIS_SENTINEL_PASSWORD (the sentinels, if they want one).
 */
export function parseSentinels(env: NodeJS.ProcessEnv): SentinelTarget | undefined {
  const list = blankToUndefined(env.REDIS_SENTINELS);
  if (!list) return undefined;
  if (blankToUndefined(env.REDIS_URL)) throw new Error("set REDIS_URL or REDIS_SENTINELS, not both");
  const sentinels = list.split(",").map((entry) => {
    const match = /^\s*([^\s:]+|\[[0-9a-fA-F:]+\]):(\d{1,5})\s*$/.exec(entry);
    const port = Number(match?.[2]);
    if (!match || port < 1 || port > 65_535) throw new Error(`REDIS_SENTINELS: "${entry.trim()}" isn't host:port`);
    return { host: match[1].replace(/^\[|\]$/g, ""), port };
  });
  return {
    sentinels,
    name: blankToUndefined(env.REDIS_SENTINEL_NAME) ?? "mymaster",
    password: blankToUndefined(env.REDIS_PASSWORD),
    sentinelPassword: blankToUndefined(env.REDIS_SENTINEL_PASSWORD),
  };
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): Config {
  return {
    port: int(env.PORT, 8080),
    production: env.NODE_ENV === "production",
    dbPath: env.DB_PATH ?? "./data/chat.db",
    databaseUrl: blankToUndefined(env.DATABASE_URL),
    redisUrl: blankToUndefined(env.REDIS_URL),
    redisSentinel: parseSentinels(env),
    metricsPort: env.METRICS_PORT ? int(env.METRICS_PORT, 0) || undefined : undefined,
    metricsToken: blankToUndefined(env.METRICS_TOKEN),
    jwtSecret: blankToUndefined(env.JWT_SECRET),
    jwtIssuer: env.JWT_ISSUER || "chat-relay",
    accessTtlS: int(env.ACCESS_TTL_S, 15 * 60),
    refreshTtlS: int(env.REFRESH_TTL_S, 30 * 24 * 60 * 60),
    refreshReuseGraceS: nonNegativeInt(env.REFRESH_REUSE_GRACE_S, 60),
    yelpApiKey: blankToUndefined(env.YELP_API_KEY),
    authRequired: bool(env.AUTH_REQUIRED, true),
    trustProxy: parseTrustProxy(env.TRUST_PROXY),
    tlsCertPath: blankToUndefined(env.TLS_CERT_PATH),
    tlsKeyPath: blankToUndefined(env.TLS_KEY_PATH),
    hstsMaxAgeS: nonNegativeInt(env.HSTS_MAX_AGE_S, 180 * 24 * 60 * 60),
    scryptCost: int(env.SCRYPT_COST, 1 << 15),
    largeRoomMembers: int(env.LARGE_ROOM_MEMBERS, 200),
    pushCoalesceMs: nonNegativeInt(env.PUSH_COALESCE_MS, 60_000),
    instanceId: blankToUndefined(env.INSTANCE_ID),
  };
}
