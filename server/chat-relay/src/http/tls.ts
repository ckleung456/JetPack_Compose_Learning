import { readFileSync } from "node:fs";
import type { IncomingMessage } from "node:http";
import type { TLSSocket } from "node:tls";
import type { Config } from "../config.js";
import { behindProxy, forwardedProto, trustFunction, type TrustFn } from "./proxy.js";

/** The certificate chain and key this process serves HTTPS with. */
export interface TlsFiles {
  cert: Buffer;
  key: Buffer;
}

/**
 * How the server is reached securely, decided at startup:
 *
 *   TLS_CERT_PATH + TLS_KEY_PATH   this process serves https:// and wss:// itself
 *   TRUST_PROXY=<hops|addresses>   a reverse proxy in front terminates TLS; X-Forwarded-Proto says what the client used
 *   neither                        plain HTTP: development only; refused in production
 *
 * In production every request must have come over TLS (health checks excepted, for load balancers that probe over
 * plain HTTP), so a proxy that forwards plain traffic by mistake fails loudly instead of serving it.
 */
export interface Transport {
  tls?: TlsFiles;
  /** Refuse requests and WebSocket upgrades that didn't come over TLS. */
  requireTls: boolean;
  /** Which hops are trusted proxies (see proxy.ts). */
  trustProxy: TrustFn;
  /** Whether a proxy is configured in front (for the startup message). */
  behindProxy: boolean;
  hstsMaxAgeS: number;
}

export function loadTransport(config: Config): Transport {
  const { tlsCertPath: certPath, tlsKeyPath: keyPath } = config;
  if (Boolean(certPath) !== Boolean(keyPath)) {
    throw new Error("TLS_CERT_PATH and TLS_KEY_PATH must be set together");
  }
  const tls = certPath && keyPath ? { cert: readFileSync(certPath), key: readFileSync(keyPath) } : undefined;
  if (config.production && config.trustProxy === true) {
    throw new Error(
      "refusing TRUST_PROXY=true in production: it believes X-Forwarded-For from anyone, so clients can dodge the " +
        "rate limits. Set the proxies' addresses (TRUST_PROXY=10.0.0.0/8) or how many there are (TRUST_PROXY=1)"
    );
  }
  const proxied = behindProxy(config.trustProxy);
  if (config.production && !tls && !proxied) {
    throw new Error(
      "refusing to start on plain HTTP in production: set TLS_CERT_PATH and TLS_KEY_PATH, " +
        "or TRUST_PROXY behind a reverse proxy that terminates TLS"
    );
  }
  return {
    tls,
    requireTls: config.production,
    trustProxy: trustFunction(config.trustProxy),
    behindProxy: proxied,
    hstsMaxAgeS: config.hstsMaxAgeS,
  };
}

/**
 * Whether the client reached us over TLS: this process's own TLS socket, or, when the request came from a trusted
 * proxy, the X-Forwarded-Proto value the client-facing proxy set (see proxy.ts). A plain request sent straight to
 * this port can't claim https: its peer isn't a trusted proxy.
 */
export function isSecureRequest(req: IncomingMessage, trust: TrustFn): boolean {
  if ((req.socket as Partial<TLSSocket>).encrypted === true) return true;
  const proto = forwardedProto(req, trust);
  return proto === "https" || proto === "wss";
}

/** The Strict-Transport-Security value, or undefined when it is turned off. */
export function hstsHeader(maxAgeS: number): string | undefined {
  return maxAgeS > 0 ? `max-age=${maxAgeS}` : undefined;
}
