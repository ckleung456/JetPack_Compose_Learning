import { randomUUID } from "node:crypto";
import type { IncomingMessage } from "node:http";
import type { FastifyInstance } from "fastify";
import type { WebSocketServer } from "ws";
import type { Config } from "./config.js";
import { createJwtCodec } from "./auth/jwt.js";
import { PasswordHasher } from "./auth/password.js";
import { MemoryIdempotencyStore, RedisIdempotencyStore } from "./auth/idempotency.js";
import { MemorySessionStore, RedisSessionStore } from "./auth/sessions.js";
import { TokenService } from "./auth/tokens.js";
import { RedisClusterBus } from "./cluster/bus.js";
import { Metrics, processMetrics } from "./infra/metrics.js";
import { RedisPresence } from "./cluster/presence.js";
import { StreamPushQueue } from "./delivery/streamPushQueue.js";
import { buildApp } from "./http/app.js";
import { attachWebSocket } from "./http/ws.js";
import { forwardedFor } from "./http/proxy.js";
import { loadTransport } from "./http/tls.js";
import { Hub } from "./hub.js";
import { closeRedis, connectRedis, timedRedis } from "./infra/redis.js";
import { MemoryMembers, RedisMembers } from "./members/index.js";
import { FcmSender, HmsSender, JPushSender, RoutingPushSender, type PushSender } from "./push.js";
import { MemoryRateLimiter, RedisRateLimiter } from "./ratelimit/index.js";
import { MemorySeq, RedisSeq } from "./seq/index.js";
import { createStores } from "./store/index.js";
import type { Stores } from "./store/types.js";

export interface Relay {
  app: FastifyInstance;
  wss: WebSocketServer;
  hub: Hub;
  /** The database behind the API (for tests and maintenance scripts). */
  stores: Stores;
  /** Whether this process serves TLS itself (else plain HTTP, maybe behind a TLS-terminating proxy). */
  tls: boolean;
  /** What /metrics serves (on the main port, or on METRICS_PORT; see Config.metricsPort). */
  metrics: Metrics;
  /** Which implementation backs each part: real infrastructure, or the local fallback. */
  modes: {
    db: "postgres" | "sqlite";
    redis: "redis" | "sentinel" | "memory";
    cluster: "redis" | "single";
    jwt: "jose" | "mock";
    push: string;
  };
  close(): Promise<void>;
}

export interface RelayOverrides {
  push?: PushSender;
  now?: () => number;
  logger?: boolean;
}

/**
 * Wires the server from [config], choosing for each dependency the real thing when it is configured and available,
 * else its local stand-in:
 *
 *   storage   Postgres (DATABASE_URL + pg)    else SQLite file (DB_PATH)
 *   sessions  Redis (REDIS_URL + ioredis)     else in-memory
 *   limits    Redis                           else in-memory
 *   idem keys Redis                           else in-memory (register's Idempotency-Key)
 *   seq       Redis INCR, DB-persisted        else in-memory counter, DB-persisted
 *   members   Redis set per room (cache)      else in-memory cache (the database is the truth either way)
 *   cluster   Redis pub/sub + presence        else this process only (messages reach the sockets of every
 *                                             instance sharing the Redis; see ClusterBus)
 *   pushes    Redis stream, consumer group    else in-process queue (durable, shared by the instances)
 *   tokens    signed JWT (JWT_SECRET + jose)  else unsigned mock tokens (refused in production)
 */
export async function createRelay(config: Config, overrides: RelayOverrides = {}): Promise<Relay> {
  if (config.production && !config.authRequired) throw new Error("AUTH_REQUIRED=false is not allowed in production");
  // Before anything opens: in production, TLS here or a TLS-terminating proxy in front, else no start.
  const transport = loadTransport(config);

  const stores = await createStores(config);
  if (stores.kind === "postgres" && !config.authRequired) {
    await stores.close();
    // Anonymous ids are arbitrary strings; the Postgres schema keys users by uuid.
    throw new Error("AUTH_REQUIRED=false (anonymous mode) only works with the SQLite store");
  }
  const metrics = new Metrics();
  processMetrics(metrics);
  const connected = await connectRedis(config.redisSentinel ?? config.redisUrl, config.production);
  const redis = connected ? timedRedis(connected, metrics) : null;
  const jwt = await createJwtCodec(config.jwtSecret, config.jwtIssuer, config.production);

  const sessions = redis ? new RedisSessionStore(redis) : new MemorySessionStore();
  const limiter = redis ? new RedisRateLimiter(redis) : new MemoryRateLimiter();
  const idempotency = redis ? new RedisIdempotencyStore(redis) : new MemoryIdempotencyStore();
  const floor = (roomId: string) => stores.chat.lastSeq(roomId);
  const seq = redis ? new RedisSeq(redis, floor) : new MemorySeq(floor);
  const tokens = new TokenService(jwt, sessions, stores.users, {
    accessTtlS: config.accessTtlS,
    refreshTtlS: config.refreshTtlS,
    refreshReuseGraceMs: config.refreshReuseGraceS * 1000,
    yelpApiKey: config.yelpApiKey,
    // A leaked refresh token killed this session: its device gets no more pushes, and its sockets close.
    onSessionRevoked: async (session) => {
      await stores.devices.removeDevice(session.userId, session.deviceId);
      hub.closeUser(session.userId, session.sid);
    },
  });
  const push = overrides.push ?? pushFromEnv();

  const loadMembers = (roomId: string) => stores.chat.members(roomId);
  const members = redis ? new RedisMembers(redis, loadMembers) : new MemoryMembers(loadMembers, overrides.now);

  // A new identity per start (channel, presence, heartbeat), so the sockets a crashed process left in presence stay
  // dead when it comes back under the same INSTANCE_ID. The push consumer keeps the configured name.
  const instanceId = `${config.instanceId ?? "relay"}-${randomUUID().slice(0, 8)}`;
  const hub = new Hub({
    store: stores.chat,
    devices: stores.devices,
    push,
    seq,
    limiter,
    members,
    bus: redis ? new RedisClusterBus(redis, instanceId, { metrics }) : undefined,
    presence: redis ? new RedisPresence(redis, instanceId, { metrics }) : undefined,
    pushQueue: redis ? (run) => new StreamPushQueue(redis, run, { consumer: config.instanceId ?? instanceId }) : undefined,
    authRequired: config.authRequired,
    // With accounts, pushes go only to devices that are still signed in. Anonymous mode has no sessions.
    activeDevices: config.authRequired ? (userIds) => sessions.activeDeviceIds(userIds) : undefined,
    largeRoomMembers: config.largeRoomMembers,
    pushCoalesceMs: config.pushCoalesceMs,
    now: overrides.now,
    metrics,
  });

  // Before the first socket: presence heartbeat, subscriptions, push workers.
  await hub.start();

  const modes = {
    db: stores.kind,
    redis: redis ? (config.redisSentinel ? ("sentinel" as const) : ("redis" as const)) : ("memory" as const),
    cluster: redis ? ("redis" as const) : ("single" as const),
    jwt: jwt.kind,
    push: overrides.push ? "custom" : pushNames(),
  };
  const app = await buildApp({
    stores,
    tokens,
    passwords: new PasswordHasher(config.scryptCost),
    limiter,
    idempotency,
    hub,
    modes,
    // On the main port unless they have one of their own; in production only behind a token.
    metrics:
      config.metricsPort === undefined && (!config.production || config.metricsToken)
        ? { registry: metrics, token: config.metricsToken }
        : undefined,
    readiness: redis
      ? async () => {
          await redis.ping();
          // Missing events from the other instances: let the load balancer send new connections elsewhere.
          if (!hub.clusterHealthy) throw new Error("cluster events are not arriving");
        }
      : undefined,
    transport,
    now: overrides.now,
    logger: overrides.logger,
  });
  // The same address Fastify's request.ip gives REST (both use transport.trustProxy).
  const clientIp = (req: IncomingMessage) => forwardedFor(req, transport.trustProxy).client;
  const wss = attachWebSocket(app.server, {
    hub,
    tokens,
    users: stores.users,
    limiter,
    authRequired: config.authRequired,
    clientIp,
    requireTls: transport.requireTls,
    trustProxy: transport.trustProxy,
    allowQueryToken: !config.production,
  });

  return {
    app,
    wss,
    hub,
    stores,
    tls: transport.tls !== undefined,
    metrics,
    modes,
    async close() {
      wss.clients.forEach((ws) => ws.close(1001, "server shutting down"));
      wss.close();
      await app.close();
      // Pushes already queued still go out (or are in the shared stream); the stores they read from close next.
      await hub.stop();
      if (redis) await closeRedis(redis);
      await stores.close();
    },
  };
}

let senders: Record<string, PushSender> | undefined;

function pushSenders(): Record<string, PushSender> {
  if (senders) return senders;
  senders = {};
  if (process.env.GOOGLE_APPLICATION_CREDENTIALS) senders.fcm = new FcmSender();
  if (process.env.HMS_APP_ID && process.env.HMS_CLIENT_SECRET) {
    senders.hms = new HmsSender(process.env.HMS_APP_ID, process.env.HMS_CLIENT_SECRET);
  }
  if (process.env.JPUSH_APP_KEY && process.env.JPUSH_MASTER_SECRET) {
    senders.jpush = new JPushSender({
      appKey: process.env.JPUSH_APP_KEY,
      masterSecret: process.env.JPUSH_MASTER_SECRET,
      androidPackage: process.env.ANDROID_PACKAGE || "com.example.myapplication",
      xiaomiChannelId: process.env.JPUSH_XIAOMI_CHANNEL_ID || undefined,
      oppoChannelId: process.env.JPUSH_OPPO_CHANNEL_ID || undefined,
    });
  }
  return senders;
}

const pushFromEnv = () => new RoutingPushSender(pushSenders());
const pushNames = () => Object.keys(pushSenders()).join(",") || "disabled";
