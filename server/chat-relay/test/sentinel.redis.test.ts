import { randomUUID } from "node:crypto";
import { afterAll, describe, expect, it } from "vitest";
import { RedisClusterBus, type ClusterEvent } from "../src/cluster/bus.js";
import { parseSentinels } from "../src/config.js";
import { closeRedis, connectRedis, type RedisClient } from "../src/infra/redis.js";

/*
 * A real failover through Redis Sentinel: a primary, a replica and at least one sentinel watching them, e.g.
 * `REDIS_SENTINELS=127.0.0.1:26390 REDIS_SENTINEL_NAME=mymaster npm test`. Skipped unless REDIS_SENTINELS is set. It
 * forces a failover, so point it at a test setup only.
 */
const target = parseSentinels(process.env);
const client: RedisClient | null = target ? await connectRedis(target, true) : null;
const sentinel = target ? await connectRedis(`redis://${target.sentinels[0].host}:${target.sentinels[0].port}`, true) : null;
afterAll(async () => {
  if (client) await closeRedis(client);
  if (sentinel) await closeRedis(sentinel);
});

const until = async (check: () => Promise<boolean> | boolean, ms: number) => {
  const end = Date.now() + ms;
  while (!(await check())) {
    if (Date.now() > end) throw new Error("timed out");
    await new Promise((r) => setTimeout(r, 100));
  }
};
const primary = async () => ((await sentinel!.call("SENTINEL", "GET-MASTER-ADDR-BY-NAME", target!.name)) as string[]).join(":");
const role = async (c: RedisClient) => ((await c.call("ROLE")) as unknown[])[0];

describe.skipIf(!client)("Redis Sentinel", () => {
  it("finds the primary through the sentinels", async () => {
    expect(await role(client!)).toBe("master");
    await client!.call("SET", `sentinel-test:${randomUUID()}`, "1", "PX", "60000");
  });

  it("follows a failover: writes go to the new primary, and pub/sub on a duplicated connection carries on", async () => {
    const ids = [randomUUID(), randomUUID()];
    const [a, b] = [new RedisClusterBus(client!, ids[0], { pingMs: 0 }), new RedisClusterBus(client!, ids[1], { pingMs: 0 })];
    const got: ClusterEvent[] = [];
    a.onEvent((e) => got.push(e));
    await a.start();
    await b.start();
    const before = await primary();

    await sentinel!.call("SENTINEL", "FAILOVER", target!.name);
    await until(async () => (await primary()) !== before, 30_000);

    // Writes work again once the client has moved (a few may fail while it does: commands don't queue).
    const key = `sentinel-test:${randomUUID()}`;
    await until(async () => {
      try {
        await client!.call("SET", key, "after", "PX", "60000");
        return (await role(client!)) === "master";
      } catch {
        return false;
      }
    }, 30_000);
    expect(await client!.call("GET", key)).toBe("after");

    // The subscriber reconnected to the new primary too: what's published there reaches it.
    await until(async () => {
      await b.toInstance(ids[0], { kind: "rename", userId: "u", displayName: "R" });
      return got.length > 0;
    }, 30_000);
    expect(got[0]).toEqual({ kind: "rename", userId: "u", displayName: "R" });
    await a.stop();
    await b.stop();
  }, 90_000);
});
