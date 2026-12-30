import { createHash, timingSafeEqual } from "node:crypto";
import { createServer, type Server } from "node:http";
import type { Metrics } from "../infra/metrics.js";
import { bearerToken } from "./app.js";

export const METRICS_CONTENT_TYPE = "text/plain; version=0.0.4; charset=utf-8";

/** A scrape's answer: the metrics, or 401 when a token is wanted and this isn't it. */
export function scrape(metrics: Metrics, token: string | undefined, authorization: string | undefined): { status: number; body: string } {
  if (token !== undefined && !sameToken(bearerToken(authorization), token)) return { status: 401, body: "unauthorized\n" };
  return { status: 200, body: metrics.render() };
}

/** Compares digests, so the time taken says nothing about how much of the token matched. */
function sameToken(given: string | undefined, expected: string): boolean {
  if (given === undefined) return false;
  const digest = (v: string) => createHash("sha256").update(v).digest();
  return timingSafeEqual(digest(given), digest(expected));
}

/**
 * GET /metrics on a port of its own (METRICS_PORT): plain HTTP, for the cluster's network only (a Kubernetes
 * pod port the Service doesn't expose, or a firewalled one). Nothing else is served there, and nothing here touches
 * Redis or the database, so metrics stay readable while those are down, which is when they matter most.
 */
export async function serveMetrics(port: number, metrics: Metrics, token?: string): Promise<Server> {
  const server = createServer((request, response) => {
    if (request.method !== "GET" || (request.url ?? "").split("?")[0] !== "/metrics") {
      response.writeHead(404, { "content-type": "text/plain" }).end("not found\n");
      return;
    }
    const { status, body } = scrape(metrics, token, request.headers.authorization);
    response.writeHead(status, { "content-type": status === 200 ? METRICS_CONTENT_TYPE : "text/plain" }).end(body);
  });
  await new Promise<void>((resolve, reject) => {
    server.once("error", reject);
    server.listen(port, "0.0.0.0", () => resolve());
  });
  return server;
}
