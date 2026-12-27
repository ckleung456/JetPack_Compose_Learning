import { readFileSync } from "node:fs";
import type { IncomingMessage } from "node:http";
import type { TLSSocket } from "node:tls";
import type { Config } from "../config.js";

/** The certificate chain and key this process serves HTTPS with. */
export interface TlsFiles {
  cert: Buffer;
  key: Buffer;
}

/**
 * How the server is reached securely, decided at startup:
 *
 *   TLS_CERT_PATH + TLS_KEY_PATH   this process serves https:// and wss:// itself
 *   TRUST_PROXY=true               a reverse proxy in front terminates TLS; X-Forwarded-Proto says what the client used
 *   neither                        plain HTTP: development only; refused in production
 *
 * In production every request must have come over TLS (health checks excepted, for load balancers that probe over
 * plain HTTP), so a proxy that forwards plain traffic by mistake fails loudly instead of serving it.
 */
export interface Transport {
  tls?: TlsFiles;
  /** Refuse requests and WebSocket upgrades that didn't come over TLS. */
  requireTls: boolean;
  trustProxy: boolean;
  hstsMaxAgeS: number;
}

export function loadTransport(config: Config): Transport {
  const { tlsCertPath: certPath, tlsKeyPath: keyPath } = config;
  if (Boolean(certPath) !== Boolean(keyPath)) {
    throw new Error("TLS_CERT_PATH and TLS_KEY_PATH must be set together");
  }
  const tls = certPath && keyPath ? { cert: readFileSync(certPath), key: readFileSync(keyPath) } : undefined;
  if (config.production && !tls && !config.trustProxy) {
    throw new Error(
      "refusing to start on plain HTTP in production: set TLS_CERT_PATH and TLS_KEY_PATH, " +
        "or TRUST_PROXY=true behind a reverse proxy that terminates TLS"
    );
  }
  return { tls, requireTls: config.production, trustProxy: config.trustProxy, hstsMaxAgeS: config.hstsMaxAgeS };
}

/**
 * Whether the client reached us over TLS: this process's own TLS socket, or, behind a trusted proxy, the first
 * X-Forwarded-Proto value (the one the client-facing proxy set).
 */
export function isSecureRequest(req: IncomingMessage, trustProxy: boolean): boolean {
  if ((req.socket as Partial<TLSSocket>).encrypted === true) return true;
  if (!trustProxy) return false;
  const forwarded = req.headers["x-forwarded-proto"];
  const first = (Array.isArray(forwarded) ? forwarded[0] : forwarded)?.split(",")[0]?.trim().toLowerCase();
  return first === "https" || first === "wss";
}

/** The Strict-Transport-Security value, or undefined when it is turned off. */
export function hstsHeader(maxAgeS: number): string | undefined {
  return maxAgeS > 0 ? `max-age=${maxAgeS}` : undefined;
}
