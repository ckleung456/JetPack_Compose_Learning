import { createHash, randomBytes, randomUUID } from "node:crypto";
import type { User, UserStore } from "../store/types.js";
import { unauthorized } from "../util/errors.js";
import type { JwtCodec } from "./jwt.js";
import type { Session, SessionStore } from "./sessions.js";

export interface PublicUser {
  id: string;
  email: string;
  displayName: string;
}

/** What register, login and refresh return. Times are milliseconds since epoch. */
export interface TokenBundle {
  tokenType: "Bearer";
  accessToken: string;
  accessExpiresAt: number;
  refreshToken: string;
  refreshExpiresAt: number;
  user: PublicUser;
  /**
   * The Yelp Fusion key for the app's Business tab, or null when the server has none (the app then uses its own
   * build-time key). Handing a third-party key to clients is a demo shortcut: anyone signed in can extract it. In
   * production, proxy Yelp through this server (the key never leaves it) or mint short-lived scoped credentials.
   */
  yelp: { apiKey: string; expiresAt: number } | null;
}

/** Who made an authenticated request. */
export interface AuthContext {
  userId: string;
  sid: string;
  /** When the access token expires (ms), so a socket can be closed then. */
  expiresAt: number;
}

export interface TokenServiceOptions {
  accessTtlS: number;
  refreshTtlS: number;
  yelpApiKey?: string;
  /** How long a token version is trusted from this process's memory before Redis/the DB is asked again. */
  versionCacheMs?: number;
  /**
   * How long after a rotation the old refresh token still counts as a retry of a lost response instead of reuse
   * (see SessionStore.rotate). Default 60 s; 0 turns the grace off.
   */
  refreshReuseGraceMs?: number;
  /**
   * Called after a session was revoked because its refresh token was reused, so the caller can forget that device's
   * push registration and close its sockets.
   */
  onSessionRevoked?: (session: Session) => Promise<void>;
  now?: () => number;
}

export const toPublicUser = (u: User): PublicUser => ({ id: u.id, email: u.email, displayName: u.displayName });

export const VERSION_CACHE_MAX = 10_000;
const VERSION_CACHE_SWEEP_EVERY = 1_000;

const sha256 = (s: string) => createHash("sha256").update(s).digest("base64url");

/**
 * Issues and checks tokens:
 * - access token: a short-lived JWT (sub, sid, ver), checked without a database hit except for the token version;
 * - refresh token: 32 random bytes, single use, rotated on every refresh, with reuse detection (see SessionStore).
 */
export class TokenService {
  /**
   * Token versions trusted for [versionCacheMs], in front of Redis or the memory store. Expired entries are dropped
   * every [VERSION_CACHE_SWEEP_EVERY] lookups, and it holds at most [VERSION_CACHE_MAX] (the oldest go first): a
   * dropped entry only costs one more lookup.
   */
  private versionCache = new Map<string, { version: number; until: number }>();
  private versionLookups = 0;
  private readonly now: () => number;

  constructor(
    private readonly jwt: JwtCodec,
    private readonly sessions: SessionStore,
    private readonly users: UserStore,
    private readonly options: TokenServiceOptions
  ) {
    this.now = options.now ?? Date.now;
  }

  get jwtKind() {
    return this.jwt.kind;
  }

  /**
   * Starts a session for [user] on [deviceId], replacing any session the user already has on that device. So signing
   * in is idempotent per device: a login or registration retried after a lost response leaves one working session,
   * not an orphan refresh token nobody holds.
   */
  async issue(user: User, deviceId: string): Promise<TokenBundle> {
    await this.sessions.revokeDevice(user.id, deviceId);
    const session: Session = { sid: randomUUID(), userId: user.id, deviceId };
    const refreshToken = randomBytes(32).toString("base64url");
    await this.sessions.create(session, sha256(refreshToken), this.options.refreshTtlS);
    await this.sessions.setVersion(user.id, user.tokenVersion);
    return this.bundle(user, session, refreshToken);
  }

  /** Exchanges a refresh token for a new pair. The old refresh token stops working. */
  async rotate(refreshToken: string): Promise<TokenBundle> {
    const next = randomBytes(32).toString("base64url");
    const result = await this.sessions.rotate(
      sha256(refreshToken),
      sha256(next),
      this.options.refreshTtlS,
      this.options.refreshReuseGraceMs ?? 60_000
    );
    if (result.status === "invalid") throw unauthorized("invalid_refresh_token");
    if (result.status === "reused") {
      await this.options.onSessionRevoked?.(result.session);
      throw unauthorized("session_revoked", "refresh token reuse detected");
    }
    const user = await this.users.findById(result.session.userId);
    if (!user) {
      await this.sessions.revoke(result.session.sid);
      throw unauthorized("invalid_refresh_token");
    }
    return this.bundle(user, result.session, next);
  }

  /** Signs out one device. */
  async revoke(sid: string): Promise<Session | undefined> {
    return this.sessions.revoke(sid);
  }

  /** Signs out every device: their refresh tokens die now, and so do access tokens already issued (token version). */
  async revokeAll(userId: string): Promise<string[]> {
    const version = await this.users.bumpTokenVersion(userId);
    this.cacheVersion(userId, version);
    return this.sessions.revokeAll(userId, version);
  }

  /**
   * Checks an access token: signature and expiry (or the mock's expiry), then the token version, so "sign out
   * everywhere" takes effect within [versionCacheMs] on other server instances and at once on this one.
   * [checkSession] also requires the session to still exist (a single-device sign out); the WebSocket upgrade uses it.
   */
  async verifyAccess(token: string, { checkSession = false } = {}): Promise<AuthContext> {
    let claims;
    try {
      claims = await this.jwt.verify(token);
    } catch {
      throw unauthorized("invalid_token");
    }
    if (claims.ver !== (await this.currentVersion(claims.sub))) throw unauthorized("token_revoked");
    if (checkSession && !(await this.sessions.isActive(claims.sid))) throw unauthorized("token_revoked");
    return { userId: claims.sub, sid: claims.sid, expiresAt: claims.exp * 1000 };
  }

  private get cacheMs() {
    return this.options.versionCacheMs ?? 30_000;
  }

  private async currentVersion(userId: string): Promise<number> {
    if (++this.versionLookups % VERSION_CACHE_SWEEP_EVERY === 0) this.sweepVersionCache();
    const cached = this.versionCache.get(userId);
    if (cached && cached.until > this.now()) return cached.version;
    let version = await this.sessions.getVersion(userId);
    if (version === null) {
      version = (await this.users.findById(userId))?.tokenVersion ?? -1;
      if (version >= 0) await this.sessions.setVersion(userId, version);
    }
    this.cacheVersion(userId, version);
    return version;
  }

  private cacheVersion(userId: string, version: number) {
    // Re-inserted, so the Map's order stays oldest first.
    this.versionCache.delete(userId);
    this.versionCache.set(userId, { version, until: this.now() + this.cacheMs });
    while (this.versionCache.size > VERSION_CACHE_MAX) {
      this.versionCache.delete(this.versionCache.keys().next().value!);
    }
  }

  private sweepVersionCache() {
    const now = this.now();
    for (const [userId, { until }] of this.versionCache) if (until <= now) this.versionCache.delete(userId);
  }

  /** How many token versions are cached, for tests. */
  get versionCacheSize() {
    return this.versionCache.size;
  }

  private async bundle(user: User, session: Session, refreshToken: string): Promise<TokenBundle> {
    const now = this.now();
    const accessExpiresAt = now + this.options.accessTtlS * 1000;
    const accessToken = await this.jwt.sign(
      { sub: user.id, sid: session.sid, ver: user.tokenVersion },
      this.options.accessTtlS
    );
    return {
      tokenType: "Bearer",
      accessToken,
      accessExpiresAt,
      refreshToken,
      refreshExpiresAt: now + this.options.refreshTtlS * 1000,
      user: toPublicUser(user),
      // Tied to the access token's lifetime, so a signed-out client loses it with the next refresh.
      yelp: this.options.yelpApiKey ? { apiKey: this.options.yelpApiKey, expiresAt: accessExpiresAt } : null,
    };
  }
}
