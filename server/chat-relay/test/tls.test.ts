import { readFileSync } from "node:fs";
import { request } from "node:https";
import { join } from "node:path";
import { afterEach, describe, expect, it } from "vitest";
import WebSocket from "ws";
import { loadConfig, type Config } from "../src/config.js";
import { trustFunction } from "../src/http/proxy.js";
import { trustFunction } from "../src/http/proxy.js";
import { isSecureRequest } from "../src/http/tls.js";
import { createRelay, type Relay } from "../src/server.js";

const fixtures = join(import.meta.dirname, "fixtures", "tls");
const ca = readFileSync(join(fixtures, "ca.crt"));
const tlsFiles = { tlsCertPath: join(fixtures, "server.crt"), tlsKeyPath: join(fixtures, "server.key") };
const nopush = { send: async () => [] };

const testConfig = (overrides: Partial<Config> = {}): Config => ({
  ...loadConfig({}),
  dbPath: ":memory:",
  scryptCost: 1 << 10,
  ...overrides,
});
/** Production needs signed tokens; this one is for tests only. */
const production = (overrides: Partial<Config> = {}) =>
  testConfig({ production: true, jwtSecret: "t".repeat(32), ...overrides });

describe("TLS", () => {
  let relay: Relay | undefined;
  afterEach(async () => {
    await relay?.close();
    relay = undefined;
  });

  const start = async (config: Config) => {
    relay = await createRelay(config, { push: nopush });
    return relay;
  };

  /** A GET over https to the running relay, trusting only the test CA. */
  const httpsGet = (port: number, path: string) =>
    new Promise<{ status: number; headers: Record<string, unknown>; body: string }>((resolve, reject) => {
      const req = request({ host: "127.0.0.1", port, path, ca, servername: "localhost" }, (res) => {
        let body = "";
        res.on("data", (d) => (body += d));
        res.on("end", () => resolve({ status: res.statusCode ?? 0, headers: res.headers, body }));
      });
      req.on("error", reject);
      req.end();
    });

  const httpsPost = (port: number, path: string, payload: object) =>
    new Promise<{ status: number; body: string }>((resolve, reject) => {
      const body = JSON.stringify(payload);
      const req = request(
        {
          host: "127.0.0.1",
          port,
          path,
          method: "POST",
          ca,
          servername: "localhost",
          headers: { "content-type": "application/json", "content-length": Buffer.byteLength(body) },
        },
        (res) => {
          let text = "";
          res.on("data", (d) => (text += d));
          res.on("end", () => resolve({ status: res.statusCode ?? 0, body: text }));
        }
      );
      req.on("error", reject);
      req.end(body);
    });

  describe("startup", () => {
    it("refuses plain HTTP in production", async () => {
      await expect(start(production())).rejects.toThrow(/plain HTTP in production/);
    });

    it("starts in production behind a TLS-terminating proxy, or with its own certificate", async () => {
      expect((await start(production({ trustProxy: 1 }))).tls).toBe(false);
      await relay!.close();
      expect((await start(production(tlsFiles))).tls).toBe(true);
    });

    it("needs the certificate and its key together", async () => {
      await expect(start(testConfig({ tlsCertPath: tlsFiles.tlsCertPath }))).rejects.toThrow(/set together/);
    });

    it("allows plain HTTP in development", async () => {
      expect((await start(testConfig())).tls).toBe(false);
    });
  });

  describe("behind a proxy in production", () => {
    const inject = (r: Relay, url: string, proto?: string) =>
      r.app.inject({ method: "GET", url, headers: proto ? { "x-forwarded-proto": proto } : {} });

    it("refuses requests the client sent over plain HTTP, except health checks", async () => {
      const r = await start(production({ trustProxy: 1 }));

      const plain = await inject(r, "/v1/me", "http");
      expect(plain.statusCode).toBe(403);
      expect(plain.json().error.code).toBe("https_required");
      expect((await inject(r, "/v1/me")).statusCode).toBe(403); // no header: not known to be TLS
      expect((await inject(r, "/healthz", "http")).statusCode).toBe(200);
    });

    it("serves requests that came over TLS, with HSTS", async () => {
      const r = await start(production({ trustProxy: 1 }));

      const res = await inject(r, "/v1/me", "https");
      expect(res.statusCode).toBe(401); // reached the route: it needs a token
      expect(res.headers["strict-transport-security"]).toBe("max-age=15552000");
      // One proxy: only the value it added (the last) counts; whatever the client put before it is ignored.
      expect((await inject(r, "/v1/me", "https, http")).statusCode).toBe(403);
      expect((await inject(r, "/v1/me", "http, https")).statusCode).toBe(401);
    });

    it("refuses TRUST_PROXY=true, which would believe any client's X-Forwarded-For", async () => {
      await expect(start(production({ trustProxy: true }))).rejects.toThrow(/TRUST_PROXY=true in production/);
    });

    it("ignores X-Forwarded-Proto from a peer that isn't the configured proxy", async () => {
      // The proxy is 10.0.0.0/8; this request comes straight from 127.0.0.1, as if someone reached the port directly.
      const r = await start(production({ trustProxy: ["10.0.0.0/8"] }));
      expect((await inject(r, "/v1/me", "https")).statusCode).toBe(403);
      const viaProxy = await r.app.inject({
        method: "GET",
        url: "/v1/me",
        remoteAddress: "10.1.2.3",
        headers: { "x-forwarded-proto": "https" },
      });
      expect(viaProxy.statusCode).toBe(401); // past the TLS check: it needs a token
    });

    it("refuses WebSocket upgrades the client sent over plain HTTP", async () => {
      const r = await start(production({ trustProxy: 1 }));
      await r.app.listen({ port: 0, host: "127.0.0.1" });
      const { port } = r.app.server.address() as { port: number };

      const status = (proto: string) =>
        new Promise<number>((resolve) => {
          const ws = new WebSocket(`ws://127.0.0.1:${port}/ws`, { headers: { "x-forwarded-proto": proto } });
          ws.on("unexpected-response", (_req, res) => resolve(res.statusCode ?? 0));
          ws.on("open", () => resolve(101));
          ws.on("error", () => {});
        });
      expect(await status("http")).toBe(403);
      expect(await status("https")).toBe(401); // past the TLS check: it needs a token
    });
  });

  describe("with its own certificate", () => {
    it("serves HTTPS and wss://, with HSTS", async () => {
      const r = await start(production(tlsFiles));
      await r.app.listen({ port: 0, host: "127.0.0.1" });
      const { port } = r.app.server.address() as { port: number };

      const health = await httpsGet(port, "/healthz");
      expect(health.status).toBe(200);
      expect(health.headers["strict-transport-security"]).toBe("max-age=15552000");

      const registered = await httpsPost(port, "/v1/auth/register", {
        email: "t@example.test",
        password: "long enough",
        displayName: "T",
        deviceId: "d1",
      });
      expect(registered.status).toBe(201);
      const { accessToken } = JSON.parse(registered.body);

      const frames: any[] = [];
      const ws = new WebSocket(`wss://127.0.0.1:${port}/ws`, {
        ca,
        servername: "localhost",
        headers: { authorization: `Bearer ${accessToken}` },
      });
      await new Promise<void>((resolve, reject) => {
        ws.on("open", () => resolve());
        ws.on("unexpected-response", (_req, res) => reject(new Error(`upgrade ${res.statusCode}`)));
        ws.on("error", reject);
      });
      ws.on("message", (d) => frames.push(JSON.parse(d.toString())));
      ws.send(JSON.stringify({ type: "hello", rooms: [], v: 4 }));
      for (let i = 0; i < 100 && frames.length === 0; i++) await new Promise((r) => setTimeout(r, 10));
      expect(frames[0]).toEqual({ type: "welcome", v: 5 });
      ws.close();
    });

    it("is refused by a client that doesn't trust its certificate", async () => {
      const r = await start(testConfig(tlsFiles));
      await r.app.listen({ port: 0, host: "127.0.0.1" });
      const { port } = r.app.server.address() as { port: number };

      const untrusted = new Promise<string>((resolve) => {
        const req = request({ host: "127.0.0.1", port, path: "/healthz" }, () => resolve("connected"));
        req.on("error", (e: NodeJS.ErrnoException) => resolve(e.code ?? "error"));
        req.end();
      });
      expect(await untrusted).toMatch(/SELF_SIGNED|UNABLE_TO_VERIFY|CERT/);
    });

    it("sends no HSTS header when it is turned off", async () => {
      const r = await start(testConfig({ ...tlsFiles, hstsMaxAgeS: 0 }));
      await r.app.listen({ port: 0, host: "127.0.0.1" });
      const { port } = r.app.server.address() as { port: number };

      expect((await httpsGet(port, "/healthz")).headers["strict-transport-security"]).toBeUndefined();
    });
  });

  it("only trusts X-Forwarded-Proto behind a trusted proxy", () => {
    const req = (proto: string, encrypted = false) =>
      ({ headers: { "x-forwarded-proto": proto }, socket: { encrypted, remoteAddress: "127.0.0.1" } }) as never;
    const none = trustFunction(false);
    const oneHop = trustFunction(1);
    const twoHops = trustFunction(2);
    expect(isSecureRequest(req("https"), none)).toBe(false);
    expect(isSecureRequest(req("https"), oneHop)).toBe(true);
    expect(isSecureRequest(req("http , HTTPS"), oneHop)).toBe(true);
    expect(isSecureRequest(req("HTTPS , http"), oneHop)).toBe(false);
    expect(isSecureRequest(req("http"), oneHop)).toBe(false);
    expect(isSecureRequest(req("http", true), none)).toBe(true);
    // Two appending proxies: the client-facing one's value is second from the right.
    const twoProxies = (proto: string) =>
      ({
        headers: { "x-forwarded-proto": proto, "x-forwarded-for": "198.51.100.7, 10.0.0.2" },
        socket: { encrypted: false, remoteAddress: "10.0.0.3" },
      }) as never;
    expect(isSecureRequest(twoProxies("https, http"), twoHops)).toBe(true);
    expect(isSecureRequest(twoProxies("http, https, http"), twoHops)).toBe(true);
    expect(isSecureRequest(twoProxies("https, http, http"), twoHops)).toBe(false);
    // Proxies that overwrite leave a single value.
    expect(isSecureRequest(twoProxies("https"), twoHops)).toBe(true);
  });
});
