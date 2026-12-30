import type { AddressInfo } from "node:net";
import { afterEach, describe, expect, it } from "vitest";
import { loadConfig, parseSentinels, type Config } from "../src/config.js";
import { Metrics } from "../src/infra/metrics.js";
import { connectionOptions, describeTarget, REDIS_OPTIONS } from "../src/infra/redis.js";
import { scrape, serveMetrics } from "../src/http/metrics.js";
import { createRelay, type Relay } from "../src/server.js";

describe("metrics registry", () => {
  it("renders counters and gauges with labels, in the Prometheus text format", () => {
    const m = new Metrics();
    const c = m.counter("relay_things_total", "Things.");
    c.inc();
    c.inc({ kind: "a" }, 2);
    c.inc({ kind: 'q"uote\\' });
    m.gauge("relay_level", "Level.").set(0.5);
    m.gaugeFn("relay_by_state", "By state.", () => ({ up: 1, down: 0 }), "state");

    expect(m.render()).toBe(
      [
        "# HELP relay_things_total Things.",
        "# TYPE relay_things_total counter",
        "relay_things_total 1",
        'relay_things_total{kind="a"} 2',
        'relay_things_total{kind="q\\"uote\\\\"} 1',
        "# HELP relay_level Level.",
        "# TYPE relay_level gauge",
        "relay_level 0.5",
        "# HELP relay_by_state By state.",
        "# TYPE relay_by_state gauge",
        'relay_by_state{state="up"} 1',
        'relay_by_state{state="down"} 0',
        "",
      ].join("\n")
    );
  });

  it("histograms count cumulatively per bucket, with +Inf, sum and count", () => {
    const m = new Metrics();
    const h = m.histogram("relay_wait_seconds", "Wait.", [0.1, 1]);
    for (const v of [0.05, 0.5, 2]) h.observe(v, { op: "x" });

    expect(m.render().split("\n").slice(2, 7)).toEqual([
      'relay_wait_seconds_bucket{op="x",le="0.1"} 1',
      'relay_wait_seconds_bucket{op="x",le="1"} 2',
      'relay_wait_seconds_bucket{op="x",le="+Inf"} 3',
      'relay_wait_seconds_sum{op="x"} 2.55',
      'relay_wait_seconds_count{op="x"} 3',
    ]);
  });

  it("declaring a name twice gives the same metric; a gauge that throws is left out of the scrape", () => {
    const m = new Metrics();
    m.counter("relay_x_total", "X.").inc();
    m.counter("relay_x_total", "X.").inc();
    m.gaugeFn("relay_broken", "Broken.", () => {
      throw new Error("no");
    });

    expect(m.value("relay_x_total")).toBe(2);
    expect(m.render()).not.toContain("relay_broken");
  });

  it("times work into a histogram, also when it fails", async () => {
    const m = new Metrics();
    const h = m.histogram("relay_op_seconds", "Op.", [10]);
    await h.time(async () => 1);
    await expect(h.time(async () => Promise.reject(new Error("x")))).rejects.toThrow("x");

    expect(m.value("relay_op_seconds_count")).toBe(2);
  });
});

describe("serving metrics", () => {
  let relay: Relay | undefined;
  afterEach(async () => {
    await relay?.close();
    relay = undefined;
  });
  const config = (overrides: Partial<Config> = {}): Config => ({ ...loadConfig({}), dbPath: ":memory:", scryptCost: 1 << 10, ...overrides });
  const start = async (c: Config) => (relay = await createRelay(c, { push: { send: async () => [] } }));
  const get = (r: Relay, headers: Record<string, string> = {}) => r.app.inject({ method: "GET", url: "/metrics", headers });

  it("wants the token when one is set, compared in constant time", () => {
    const m = new Metrics();
    expect(scrape(m, undefined, undefined).status).toBe(200);
    expect(scrape(m, "s3cret", undefined).status).toBe(401);
    expect(scrape(m, "s3cret", "Bearer wrong").status).toBe(401);
    expect(scrape(m, "s3cret", "Bearer s3cret").status).toBe(200);
  });

  it("in development, on the main port, with the hub's and the process's metrics", async () => {
    const r = await start(config());
    const res = await get(r);

    expect(res.statusCode).toBe(200);
    expect(res.headers["content-type"]).toContain("text/plain; version=0.0.4");
    for (const name of ["relay_sockets", "relay_users_connected", "relay_event_loop_delay_seconds", "relay_messages_total"]) {
      expect(res.body).toContain(`# TYPE ${name} `);
    }
  });

  it("in production, not on the main port without a token; with one, only for its bearer", async () => {
    const production: Partial<Config> = { production: true, jwtSecret: "t".repeat(32), trustProxy: 1 };
    const open = await start(config(production));
    expect((await get(open, { "x-forwarded-proto": "https" })).statusCode).toBe(404);
    await open.close();
    relay = undefined;

    const guarded = await start(config({ ...production, metricsToken: "s3cret" }));
    expect((await get(guarded, { "x-forwarded-proto": "https" })).statusCode).toBe(401);
    expect((await get(guarded, { "x-forwarded-proto": "https", authorization: "Bearer s3cret" })).statusCode).toBe(200);
  });

  it("with METRICS_PORT, only on that port: a listener of its own, serving nothing else", async () => {
    const r = await start(config({ metricsPort: 1 }));
    expect((await get(r)).statusCode).toBe(404);

    const server = await serveMetrics(0, r.metrics, "s3cret");
    const base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
    try {
      expect((await fetch(`${base}/metrics`)).status).toBe(401);
      const ok = await fetch(`${base}/metrics`, { headers: { authorization: "Bearer s3cret" } });
      expect(ok.status).toBe(200);
      expect(await ok.text()).toContain("relay_sockets");
      expect((await fetch(`${base}/v1/rooms`)).status).toBe(404);
    } finally {
      server.close();
    }
  });
});

describe("Redis Sentinel settings", () => {
  it("reads the sentinels, the primary's name (default mymaster) and the passwords", () => {
    expect(parseSentinels({})).toBeUndefined();
    expect(
      parseSentinels({
        REDIS_SENTINELS: "s1:26379, 10.0.0.2:26380,[fd00::3]:26381",
        REDIS_PASSWORD: "data",
        REDIS_SENTINEL_PASSWORD: "sent",
      })
    ).toEqual({
      sentinels: [
        { host: "s1", port: 26379 },
        { host: "10.0.0.2", port: 26380 },
        { host: "fd00::3", port: 26381 },
      ],
      name: "mymaster",
      password: "data",
      sentinelPassword: "sent",
    });
    expect(parseSentinels({ REDIS_SENTINELS: "s1:26379", REDIS_SENTINEL_NAME: "relay" })?.name).toBe("relay");
  });

  it("refuses a malformed entry, and REDIS_URL with REDIS_SENTINELS (which one would it be?)", () => {
    expect(() => parseSentinels({ REDIS_SENTINELS: "s1" })).toThrow(/isn't host:port/);
    expect(() => parseSentinels({ REDIS_SENTINELS: "s1:99999" })).toThrow(/isn't host:port/);
    expect(() => parseSentinels({ REDIS_SENTINELS: "s1:26379", REDIS_URL: "redis://x" })).toThrow(/not both/);
  });

  it("connects through the sentinels to the primary, following failovers, with the same backoff as the nodes", () => {
    const options = connectionOptions({ sentinels: [{ host: "s1", port: 26379 }], name: "mymaster", password: "p" });

    expect(options).toMatchObject({
      sentinels: [{ host: "s1", port: 26379 }],
      name: "mymaster",
      role: "master",
      password: "p",
      failoverDetector: true,
      retryStrategy: REDIS_OPTIONS.retryStrategy,
      reconnectOnError: REDIS_OPTIONS.reconnectOnError,
      enableOfflineQueue: false,
    });
    expect((options.sentinelRetryStrategy as (n: number) => number)(1)).toBeLessThan(100);
    expect(connectionOptions("redis://x")).not.toHaveProperty("sentinels");
  });

  it("describes where it connects without a password", () => {
    expect(describeTarget("redis://:hunter2@cache.internal:6380/0")).toBe("redis://cache.internal:6380");
    expect(describeTarget({ sentinels: [{ host: "a", port: 1 }, { host: "b", port: 2 }], name: "mymaster" })).toBe(
      'sentinel "mymaster" via 2 sentinel(s)'
    );
  });
});
