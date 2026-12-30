import { randomUUID } from "node:crypto";
import { afterAll, describe, expect, it } from "vitest";
import { RedisClusterBus, type ClusterEvent } from "../src/cluster/bus.js";
import { RedisPresence } from "../src/cluster/presence.js";
import type { PushJob } from "../src/delivery/pushQueue.js";
import { StreamPushQueue } from "../src/delivery/streamPushQueue.js";
import { Metrics } from "../src/infra/metrics.js";
import { REDIS_OPTIONS, connectDuplicate, connectRedis, timedRedis, type RedisClient } from "../src/infra/redis.js";

/*
 * The Redis side of running several instances, against a real Redis (7+): the presence Lua, pub/sub between buses,
 * and the push stream. Skipped unless REDIS_URL is set, e.g. `docker compose up -d redis` then
 * `REDIS_URL=redis://localhost:6379 npm test`. Every test uses its own key prefix (instance ids, stream name).
 */
const redis: RedisClient | null = process.env.REDIS_URL ? await connectRedis(process.env.REDIS_URL, true) : null;
afterAll(async () => {
  await redis?.quit();
});

const until = async (check: () => boolean, ms = 3_000) => {
  const end = Date.now() + ms;
  while (!check()) {
    if (Date.now() > end) throw new Error("timed out");
    await new Promise((r) => setTimeout(r, 20));
  }
};

describe.skipIf(!redis)("Redis connections", () => {
  it("all use the jittered retry and the READONLY reconnect, the duplicated ones (subscriber, stream reader) too", async () => {
    const dup = (await connectDuplicate(redis!, "test")) as unknown as { options: Record<string, unknown>; disconnect(): void };
    const main = redis as unknown as { options: Record<string, unknown> };

    for (const conn of [main, dup]) {
      expect(conn.options.retryStrategy).toBe(REDIS_OPTIONS.retryStrategy);
      expect(conn.options.reconnectOnError).toBe(REDIS_OPTIONS.reconnectOnError);
      expect(conn.options.enableOfflineQueue).toBe(false);
    }
    dup.disconnect();
  });

  it("times each command into metrics: EVAL for scripts, else its name; counts failures; reports the connection", async () => {
    const metrics = new Metrics();
    const timed = timedRedis(redis!, metrics);

    await timed.eval("return 1", 0);
    await timed.call("PUBLISH", `test:${randomUUID()}`, "x");
    await timed.ping();
    await expect(timed.call("NOSUCHCOMMAND")).rejects.toThrow();

    expect(metrics.value("relay_redis_command_seconds_count", 'command="EVAL"')).toBe(1);
    expect(metrics.value("relay_redis_command_seconds_count", 'command="PUBLISH"')).toBe(1);
    expect(metrics.value("relay_redis_command_seconds_count", 'command="PING"')).toBe(1);
    expect(metrics.value("relay_redis_command_errors_total", 'command="NOSUCHCOMMAND",error="ERR"')).toBe(1);
    expect(metrics.value("relay_redis_up")).toBe(1);
    // Everything else is the client itself: its options, and the connections it duplicates (left untimed).
    expect((timed as unknown as { options: unknown }).options).toBe((redis as unknown as { options: unknown }).options);
    const dup = await connectDuplicate(timed, "test");
    expect(await dup.ping()).toBe("PONG");
    dup.disconnect();
  });
});

describe.skipIf(!redis)("RedisPresence", () => {
  const presence = (id: string) => new RedisPresence(redis!, id, { heartbeatMs: 0, deadAfterMs: 1_000 });

  it("reports the sockets on other live instances, with their installs", async () => {
    const [a, b] = [presence(randomUUID()), presence(randomUUID())];
    const user = randomUUID();
    await a.start();
    await b.start();
    await b.connected("c1", user, null);
    await b.connected("c1", user, "phone"); // the hello said which install
    await a.connected("c2", user, "tablet");

    const seen = await a.remote([user, randomUUID()]);

    expect(seen.get(user)).toEqual([{ instanceId: (b as any).instanceId, deviceId: "phone" }]);
    expect(seen.size).toBe(1);
    await a.stop();
    await b.stop();
  });

  it("ignores and deletes the sockets of an instance whose heartbeat stopped", async () => {
    const [a, b] = [presence(randomUUID()), presence(randomUUID())];
    const user = randomUUID();
    await a.start();
    await b.start();
    await b.connected("c1", user, "phone");
    expect((await a.remote([user])).size).toBe(1);

    await new Promise((r) => setTimeout(r, 1_200)); // b stops beating; a keeps going
    await a.heartbeat();

    expect((await a.remote([user])).size).toBe(0);
    expect(await redis!.call("HLEN", `presence:${user}`)).toBe(0);
    await a.stop();
  });

  it("takes an instance's sockets out when it stops", async () => {
    const [a, b] = [presence(randomUUID()), presence(randomUUID())];
    const user = randomUUID();
    await a.start();
    await b.start();
    await b.connected("c1", user, "phone");

    await b.stop();

    expect((await a.remote([user])).size).toBe(0);
    await a.stop();
  });

  it("writes its sockets again at the next heartbeat when Redis lost them (restarted empty)", async () => {
    const metrics = new Metrics();
    const a = presence(randomUUID());
    const b = new RedisPresence(redis!, randomUUID(), { heartbeatMs: 0, deadAfterMs: 1_000, metrics });
    const user = randomUUID();
    await a.start();
    await b.start();
    await b.connected("c1", user, "phone");
    await redis!.call("DEL", `presence:${user}`); // what an empty restart does to b's keys
    await redis!.call("ZREM", "relay:instances", (b as any).instanceId);
    await a.heartbeat();
    expect((await a.remote([user])).size).toBe(0);

    await b.heartbeat();

    expect((await a.remote([user])).get(user)).toEqual([{ instanceId: (b as any).instanceId, deviceId: "phone" }]);
    expect(metrics.value("relay_presence_rewrites_total", 'reason="lost"')).toBe(1);
    expect(metrics.value("relay_presence_rewritten_sockets_total")).toBe(1);
    await a.stop();
    await b.stop();
  });

  it("writes them again after a stall long enough that the others deleted them as dead", async () => {
    const [a, b] = [presence(randomUUID()), presence(randomUUID())];
    const user = randomUUID();
    await a.start();
    await b.start();
    await b.connected("c1", user, "phone");

    await new Promise((r) => setTimeout(r, 1_200)); // b stalls past deadAfterMs
    await a.heartbeat();
    expect((await a.remote([user])).size).toBe(0); // and a deletes b's sockets
    await b.heartbeat(); // b is back: its previous heartbeat is stale

    expect((await a.remote([user])).size).toBe(1);
    await a.stop();
    await b.stop();
  });

  it("doesn't write back a socket that closes while the rewrite runs", async () => {
    const b = presence(randomUUID());
    const user = randomUUID();
    await b.start();
    await b.connected("c1", user, "phone");
    await redis!.call("ZREM", "relay:instances", (b as any).instanceId);

    await Promise.all([b.heartbeat(), b.disconnected("c1", user)]);

    expect(await redis!.call("HLEN", `presence:${user}`)).toBe(0);
    await b.stop();
  });

  it("renews the presence TTL on its own schedule, for sockets open longer than it", async () => {
    const b = new RedisPresence(redis!, randomUUID(), { heartbeatMs: 0, deadAfterMs: 1_000, renewMs: 50 });
    const user = randomUUID();
    await b.start();
    await b.connected("c1", user, "phone");
    await redis!.call("PEXPIRE", `presence:${user}`, 5_000); // nearly run out

    await b.heartbeat(); // renewal not due yet
    expect(Number(await redis!.call("PTTL", `presence:${user}`))).toBeLessThanOrEqual(5_000);
    await new Promise((r) => setTimeout(r, 60));
    await b.heartbeat();

    expect(Number(await redis!.call("PTTL", `presence:${user}`))).toBeGreaterThan(60 * 60_000);
    await b.stop();
  });

  it("tells whether another instance was live since a time: false for one alone", async () => {
    // An instance set of their own: whatever else runs against this Redis isn't in it.
    const instancesKey = `test:instances:${randomUUID()}`;
    const alone = (id: string) => new RedisPresence(redis!, id, { heartbeatMs: 0, deadAfterMs: 1_000, instancesKey });
    const [a, b] = [alone(randomUUID()), alone(randomUUID())];
    const since = Date.now();
    await a.start();

    expect(await a.othersLiveSince(since)).toBe(false);
    await b.start();
    expect(await a.othersLiveSince(since)).toBe(true);
    await a.stop();
    await b.stop();
  });
});

describe.skipIf(!redis)("RedisClusterBus", () => {
  it("delivers to one instance's channel, and to all others on the shared one", async () => {
    const ids = [randomUUID(), randomUUID(), randomUUID()];
    const buses = ids.map((id) => new RedisClusterBus(redis!, id, { pingMs: 0 }));
    const got = ids.map(() => [] as ClusterEvent[]);
    buses.forEach((bus, i) => bus.onEvent((e) => got[i].push(e)));
    await Promise.all(buses.map((b) => b.start()));

    const rename: ClusterEvent = { kind: "rename", userId: "u", displayName: "Robert" };
    await buses[0].toInstance(ids[1], rename);
    await until(() => got[1].length === 1);
    await buses[0].toAll({ kind: "close_user", userId: "u" });
    await until(() => got[1].length === 2 && got[2].length === 1);

    expect(got[0]).toEqual([]); // the sender doesn't hear its own broadcast
    expect(got[1].map((e) => e.kind)).toEqual(["rename", "close_user"]);
    expect(got[2].map((e) => e.kind)).toEqual(["close_user"]);
    await Promise.all(buses.map((b) => b.stop()));
  });

  it("hears its own ping: after a silence, the next one back reports the gap once", async () => {
    const start = Date.now();
    let clock = start;
    const bus = new RedisClusterBus(redis!, randomUUID(), {
      pingMs: 0, silentAfterMs: 10_000, clockMarginMs: 5_000, now: () => clock,
    });
    const gaps: number[] = [];
    bus.onGap((since) => gaps.push(since));
    await bus.start();

    clock += 11_000; // as if pings had stopped coming back; this check notices, and its own ping comes back
    await bus.check();
    await until(() => gaps.length === 1);

    expect(gaps).toEqual([start - 5_000]); // from the last good ping, minus the clock margin
    expect(bus.healthy).toBe(true);
    await bus.check();
    expect(gaps).toHaveLength(1);
    await bus.stop();
  });

  it("after its connections are killed (as by a Redis restart), reconnects, subscribes again and reports the gap", async () => {
    const own = await connectRedis(process.env.REDIS_URL, true);
    const ids = [randomUUID(), randomUUID()];
    const [a, b] = [new RedisClusterBus(own!, ids[0], { pingMs: 0 }), new RedisClusterBus(redis!, ids[1], { pingMs: 0 })];
    const got: ClusterEvent[] = [];
    const gaps: number[] = [];
    a.onEvent((e) => got.push(e));
    a.onGap((since) => gaps.push(since));
    await a.start();
    await b.start();

    await redis!.call("CLIENT", "KILL", "TYPE", "pubsub");
    await until(() => !a.healthy);
    await until(() => {
      void a.check().catch(() => {}); // the ping that comes back once the subscription is
      return gaps.length === 1;
    }, 5_000);
    await b.toInstance(ids[0], { kind: "rename", userId: "u", displayName: "R" });
    await until(() => got.length === 1);

    expect(a.healthy).toBe(true);
    await a.stop();
    await b.stop();
    await own!.quit();
  });
});

describe.skipIf(!redis)("StreamPushQueue", () => {
  const job = (n: number): PushJob => ({
    mode: "notify",
    recipients: [{ userId: `u${n}` }],
    message: { type: "msg", id: `m${n}`, roomId: "r", roomName: "R", senderId: "s", senderName: "S", text: "hi", sentAt: n, seq: n },
  });

  it("runs each job once across the instances sharing the stream", async () => {
    const stream = `test:push:${randomUUID()}`;
    const ran: string[] = [];
    const queues = ["a", "b"].map(
      (consumer) =>
        new StreamPushQueue(redis!, async (j) => void ran.push(`${consumer}:${j.message.id}`), { consumer, stream, blockMs: 200 })
    );
    await Promise.all(queues.map((q) => q.start()));

    for (let n = 1; n <= 10; n++) queues[n % 2].enqueue(job(n));
    await until(() => ran.length === 10);

    expect(new Set(ran.map((r) => r.split(":")[1])).size).toBe(10);
    await Promise.all(queues.map((q) => q.stop()));
    await redis!.call("DEL", stream);
  });

  it("takes over a job whose instance died before acknowledging it", async () => {
    const stream = `test:push:${randomUUID()}`;
    // "dead" takes the job and never finishes it, then stops reading (as if the process died).
    const dead = new StreamPushQueue(redis!, () => new Promise(() => {}), { consumer: "dead", stream, blockMs: 200 });
    await dead.start();
    dead.enqueue(job(1));
    await until(() => (dead as any).running === 1);
    (dead as any).stopped = true;
    clearInterval((dead as any).claimTimer);
    (dead as any).reader.disconnect();

    const ran: string[] = [];
    const alive = new StreamPushQueue(redis!, async (j) => void ran.push(j.message.id), {
      consumer: "alive", stream, blockMs: 200, claimIdleMs: 100,
    });
    await alive.start();
    await new Promise((r) => setTimeout(r, 150));
    await alive.claimStale();
    await until(() => ran.length === 1);

    expect(ran).toEqual(["m1"]);
    await alive.stop();
    await redis!.call("DEL", stream);
  });

  it("creates its group again when Redis lost it (restart without persistence), and runs the jobs queued meanwhile", async () => {
    const stream = `test:push:${randomUUID()}`;
    const ran: string[] = [];
    const queue = new StreamPushQueue(redis!, async (j) => void ran.push(j.message.id), { consumer: "a", stream, blockMs: 100 });
    await queue.start();

    await redis!.call("DEL", stream); // the stream and its group are gone
    queue.enqueue(job(7)); // XADD makes a new stream, with no group yet
    await until(() => ran.length === 1);

    expect(ran).toEqual(["m7"]);
    await queue.stop();
    await redis!.call("DEL", stream);
  });

  it("moves a job that keeps failing to the dead-letter stream after its last try", async () => {
    const stream = `test:push:${randomUUID()}`;
    let tries = 0;
    const failing = new StreamPushQueue(
      redis!,
      async () => {
        tries++;
        throw new Error("push service down");
      },
      { consumer: "failing", stream, blockMs: 200, claimIdleMs: 50, maxDeliveries: 2 }
    );
    await failing.start();
    failing.enqueue(job(2));
    await until(() => tries === 1);
    for (let i = 0; i < 3; i++) {
      await new Promise((r) => setTimeout(r, 80));
      await failing.claimStale();
    }

    expect(tries).toBe(2);
    expect(await redis!.call("XLEN", `${stream}:dead`)).toBe(1);
    await failing.stop();
    await redis!.call("DEL", stream, `${stream}:dead`);
  });
});
