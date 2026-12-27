import type { IncomingMessage } from "node:http";
import { BlockList, isIP } from "node:net";

/**
 * Which reverse proxies in front of this server are trusted to report the client (X-Forwarded-For) and whether it used
 * TLS (X-Forwarded-Proto). From TRUST_PROXY:
 *
 *   false (default)            no proxy: the socket's peer is the client
 *   1, 2, ...                  that many proxies in front (each adds one X-Forwarded-For entry)
 *   10.0.0.0/8,127.0.0.1       the proxies' own addresses or ranges
 *   true                       trust every hop: development only (refused in production), because a client can then
 *                              write any X-Forwarded-For it likes and dodge every per-IP limit
 */
export type TrustProxy = boolean | number | string[];

/** Like proxy-addr: whether [address], [hop] steps from this server (0 = the socket's peer), is a trusted proxy. */
export type TrustFn = (address: string, hop: number) => boolean;

export function parseTrustProxy(raw: string | undefined): TrustProxy {
  const value = raw?.trim().toLowerCase() ?? "";
  if (["", "false", "no", "off", "0"].includes(value)) return false;
  if (["true", "yes", "on"].includes(value)) return true;
  if (/^\d+$/.test(value)) return Number(value);
  return value.split(",").map((s) => s.trim()).filter(Boolean);
}

/** Whether a proxy is configured at all. */
export const behindProxy = (setting: TrustProxy) => (Array.isArray(setting) ? setting.length > 0 : Boolean(setting));

/** The trust function for [setting]. Throws on an entry that isn't an IP address or CIDR range. */
export function trustFunction(setting: TrustProxy): TrustFn {
  if (setting === true) return () => true;
  if (setting === false) return () => false;
  if (typeof setting === "number") return (_address, hop) => hop < setting;
  const list = new BlockList();
  for (const entry of setting) {
    const [address, bits, extra] = entry.split("/");
    const family = isIP(address);
    const prefix = bits === undefined ? undefined : Number(bits);
    const maxBits = family === 6 ? 128 : 32;
    if (family === 0 || extra !== undefined || (prefix !== undefined && !(Number.isInteger(prefix) && prefix >= 0 && prefix <= maxBits))) {
      throw new Error(`TRUST_PROXY: "${entry}" is not an IP address or CIDR range`);
    }
    const type = family === 6 ? "ipv6" : "ipv4";
    if (prefix === undefined) list.addAddress(address, type);
    else list.addSubnet(address, prefix, type);
  }
  return (address) => {
    const a = normalize(address);
    const family = isIP(a);
    return family !== 0 && list.check(a, family === 6 ? "ipv6" : "ipv4");
  };
}

/**
 * The client's address, walking from the socket's peer back through X-Forwarded-For (right to left) while the hops
 * are trusted proxies: the first untrusted address is the client. A client can prepend anything it likes, but only the
 * entries the trusted proxies added are believed. [trustedHops]: how many trusted proxies the request came through.
 */
export function forwardedFor(req: IncomingMessage, trust: TrustFn): { client: string; trustedHops: number } {
  const header = req.headers["x-forwarded-for"];
  const forwarded = (Array.isArray(header) ? header.join(",") : (header ?? ""))
    .split(",")
    .map((s) => normalize(s.trim()))
    .filter(Boolean);
  const chain = [normalize(req.socket.remoteAddress ?? ""), ...forwarded.reverse()];
  let hop = 0;
  while (hop < chain.length && trust(chain[hop], hop)) hop++;
  return { client: chain[Math.min(hop, chain.length - 1)] || "unknown", trustedHops: hop };
}

/**
 * What X-Forwarded-Proto says the client used, or undefined when the request didn't come through a trusted proxy.
 * Proxies that append (one value each) put the client-facing proxy's value [trustedHops] from the right; anything
 * further left came from the client. Proxies that overwrite leave one value, which is then the answer.
 */
export function forwardedProto(req: IncomingMessage, trust: TrustFn): string | undefined {
  const { trustedHops } = forwardedFor(req, trust);
  if (trustedHops === 0) return undefined;
  const header = req.headers["x-forwarded-proto"];
  const values = (Array.isArray(header) ? header.join(",") : (header ?? ""))
    .split(",")
    .map((s) => s.trim().toLowerCase())
    .filter(Boolean);
  if (values.length === 0) return undefined;
  return values.length >= trustedHops ? values[values.length - trustedHops] : values[0];
}

/** IPv4-mapped IPv6 (how a dual-stack socket reports an IPv4 peer) as plain IPv4, so "10.0.0.0/8" matches it. */
function normalize(address: string): string {
  const mapped = /^::ffff:(\d+\.\d+\.\d+\.\d+)$/i.exec(address);
  return mapped ? mapped[1] : address;
}
