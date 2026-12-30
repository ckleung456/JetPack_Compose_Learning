import { describe, expect, it } from "vitest";
import { REDIS_OPTIONS, RETRY_BASE_MS, RETRY_CAP_MS, errorCode, reconnectOnError, retryDelay } from "../src/infra/redis.js";

describe("Redis reconnects", () => {
  it("waits up to an exponential ceiling: 100, 200, 400 ms ... capped at 3 s", () => {
    const ceilings = [1, 2, 3, 4, 5, 6, 7, 50].map((attempt) => retryDelay(attempt, () => 0.999999) + 1);
    expect(ceilings).toEqual([100, 200, 400, 800, 1_600, RETRY_CAP_MS, RETRY_CAP_MS, RETRY_CAP_MS]);
  });

  it("draws at random over the whole range (full jitter), so instances don't retry in step", () => {
    expect(retryDelay(4, () => 0)).toBe(0);
    expect(retryDelay(4, () => 0.5)).toBe(4 * RETRY_BASE_MS);
    const draws = new Set(Array.from({ length: 200 }, () => retryDelay(10)));
    expect(draws.size).toBeGreaterThan(50);
    for (const d of draws) expect(d).toBeGreaterThanOrEqual(0), expect(d).toBeLessThan(RETRY_CAP_MS);
  });

  it("reconnects when a failed-over primary answers READONLY, and not on other errors", () => {
    expect(reconnectOnError(new Error("READONLY You can't write against a read only replica."))).toBe(1);
    expect(reconnectOnError(new Error("NOSCRIPT No matching script"))).toBe(false);
    expect(reconnectOnError(new Error("ERR wrong number of arguments"))).toBe(false);
  });

  it("labels a failed command by Redis's error code, or the connection when it never got an answer", () => {
    expect(errorCode(new Error("BUSYGROUP Consumer Group name already exists"))).toBe("BUSYGROUP");
    expect(errorCode(new Error("READONLY You can't write against a read only replica."))).toBe("READONLY");
    expect(errorCode(new Error("ERR unknown command 'X'"))).toBe("ERR");
    expect(errorCode(new Error("Stream isn't writeable and enableOfflineQueue options is false"))).toBe("connection");
    expect(errorCode(new Error("connect ECONNREFUSED 127.0.0.1:6379"))).toBe("connection");
  });

  it("every connection gets these options, and fails commands fast while disconnected", () => {
    expect(REDIS_OPTIONS.retryStrategy(1)).toBeLessThan(RETRY_BASE_MS);
    expect(REDIS_OPTIONS.reconnectOnError).toBe(reconnectOnError);
    expect(REDIS_OPTIONS.enableOfflineQueue).toBe(false);
  });
});
