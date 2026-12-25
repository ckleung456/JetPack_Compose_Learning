import { randomUUID } from "node:crypto";
import { tryImport } from "../infra/optional.js";

/** What an access token says. */
export interface AccessClaims {
  /** User id. */
  sub: string;
  /** Session (refresh-token family) id: one per signed-in device. */
  sid: string;
  /** The user's token version when issued; "sign out everywhere" bumps it. */
  ver: number;
  jti: string;
  /** Seconds since epoch. */
  iat: number;
  exp: number;
}

export interface JwtCodec {
  readonly kind: "jose" | "mock";
  sign(claims: Pick<AccessClaims, "sub" | "sid" | "ver">, ttlS: number): Promise<string>;
  /** The claims of a valid, unexpired token; throws otherwise. */
  verify(token: string): Promise<AccessClaims>;
}

const AUDIENCE = "chat";

interface JoseModule {
  SignJWT: new (payload: Record<string, unknown>) => {
    setProtectedHeader(h: { alg: string; typ?: string }): any;
  };
  jwtVerify(
    token: string,
    key: Uint8Array,
    options: { issuer: string; audience: string; algorithms: string[] }
  ): Promise<{ payload: Record<string, unknown> }>;
}

/** Real JWTs: HS256 through the `jose` package, with issuer and audience checked. */
class JoseJwt implements JwtCodec {
  readonly kind = "jose" as const;
  private readonly key: Uint8Array;

  constructor(private readonly jose: JoseModule, secret: string, private readonly issuer: string) {
    this.key = new TextEncoder().encode(secret);
  }

  async sign(claims: Pick<AccessClaims, "sub" | "sid" | "ver">, ttlS: number): Promise<string> {
    return new this.jose.SignJWT({ sid: claims.sid, ver: claims.ver })
      .setProtectedHeader({ alg: "HS256", typ: "JWT" })
      .setSubject(claims.sub)
      .setIssuer(this.issuer)
      .setAudience(AUDIENCE)
      .setJti(randomUUID())
      .setIssuedAt()
      .setExpirationTime(`${ttlS}s`)
      .sign(this.key);
  }

  async verify(token: string): Promise<AccessClaims> {
    const { payload } = await this.jose.jwtVerify(token, this.key, {
      issuer: this.issuer,
      audience: AUDIENCE,
      algorithms: ["HS256"],
    });
    return toClaims(payload);
  }
}

/**
 * DEMO ONLY: used when JWT_SECRET or the `jose` package is missing. Same claims and expiry as a real token, but
 * **unsigned** (`mock.<base64url payload>.unsigned`): anyone can forge one. It exists so the whole flow (login,
 * refresh, rotation, revocation) can be tried with nothing configured. Startup refuses it when NODE_ENV=production.
 * Revocation still works, because sessions and token versions are checked server-side either way.
 */
class MockJwt implements JwtCodec {
  readonly kind = "mock" as const;

  async sign(claims: Pick<AccessClaims, "sub" | "sid" | "ver">, ttlS: number): Promise<string> {
    const iat = Math.floor(Date.now() / 1000);
    const payload: AccessClaims = { ...claims, jti: randomUUID(), iat, exp: iat + ttlS };
    return `mock.${Buffer.from(JSON.stringify(payload)).toString("base64url")}.unsigned`;
  }

  async verify(token: string): Promise<AccessClaims> {
    const [prefix, body, suffix] = token.split(".");
    if (prefix !== "mock" || suffix !== "unsigned" || !body) throw new Error("not a mock token");
    const claims = toClaims(JSON.parse(Buffer.from(body, "base64url").toString("utf8")));
    if (claims.exp * 1000 <= Date.now()) throw new Error("token expired");
    return claims;
  }
}

function toClaims(p: Record<string, unknown>): AccessClaims {
  if (typeof p.sub !== "string" || typeof p.sid !== "string" || typeof p.ver !== "number" || typeof p.exp !== "number") {
    throw new Error("malformed token claims");
  }
  return { sub: p.sub, sid: p.sid, ver: p.ver, jti: String(p.jti ?? ""), iat: Number(p.iat ?? 0), exp: p.exp };
}

/** Real JWTs when a secret of at least 32 bytes is set and `jose` is installed; otherwise the mock codec. */
export async function createJwtCodec(secret: string | undefined, issuer: string, production: boolean): Promise<JwtCodec> {
  const strong = !!secret && Buffer.byteLength(secret) >= 32;
  const jose = strong ? await tryImport<JoseModule>("jose") : null;
  if (strong && jose) return new JoseJwt(jose, secret!, issuer);

  const reason = !secret ? "JWT_SECRET is not set" : !strong ? "JWT_SECRET is shorter than 32 bytes" : "'jose' is not installed";
  if (production) throw new Error(`refusing to start with unsigned mock tokens in production: ${reason}`);
  console.warn(`JWT: ${reason}; issuing UNSIGNED mock access tokens (demo only)`);
  return new MockJwt();
}

export { MockJwt as _MockJwtForTests };
