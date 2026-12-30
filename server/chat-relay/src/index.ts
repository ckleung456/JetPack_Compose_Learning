import { loadConfig } from "./config.js";
import { serveMetrics } from "./http/metrics.js";
import { behindProxy as proxied } from "./http/proxy.js";
import { createRelay } from "./server.js";

const config = loadConfig();
const relay = await createRelay(config);
const { db, redis, cluster, jwt, push } = relay.modes;
console.log(`Modes: db=${db} redis=${redis} cluster=${cluster} jwt=${jwt} push=${push} auth=${config.authRequired ? "required" : "anonymous"}`);
if (config.yelpApiKey === undefined) console.log("Yelp: no YELP_API_KEY; only debug builds of the app have a key of their own");

await relay.app.listen({ port: config.port, host: "0.0.0.0" });
const scheme = relay.tls ? "https" : "http";
const behindProxy = !relay.tls && proxied(config.trustProxy) ? ", TLS at the proxy" : "";
console.log(`chat-relay listening on ${scheme}://0.0.0.0:${config.port}${behindProxy} (REST /v1, WebSocket /ws)`);
const metricsServer =
  config.metricsPort !== undefined ? await serveMetrics(config.metricsPort, relay.metrics, config.metricsToken) : undefined;
if (metricsServer) console.log(`Metrics: http://0.0.0.0:${config.metricsPort}/metrics${config.metricsToken ? " (token)" : ""}`);
else if (config.production && !config.metricsToken) console.log("Metrics: off (set METRICS_PORT, or METRICS_TOKEN for /metrics on this port)");
else console.log(`Metrics: /metrics on port ${config.port}${config.metricsToken ? " (token)" : ""}`);

let closing = false;
const shutdown = async () => {
  if (closing) return;
  closing = true;
  try {
    metricsServer?.close();
    await relay.close();
  } finally {
    process.exit(0);
  }
};
process.on("SIGTERM", shutdown);
process.on("SIGINT", shutdown);
