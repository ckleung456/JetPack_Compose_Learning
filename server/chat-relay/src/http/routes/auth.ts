import { createHash } from "node:crypto";
import type { FastifyPluginAsync } from "fastify";
import { toPublicUser } from "../../auth/tokens.js";
import { LIMITS_RATE } from "../../ratelimit/index.js";
import { uuidv7 } from "../../util/ids.js";
import { AppError, unauthorized } from "../../util/errors.js";
import { checkPassword, enforceLimit, type AppDeps, type RequireAuth } from "../app.js";
import { cleanDisplayName, deviceIdSchema, displayNameSchema, emailSchema, normalizeEmail, passwordSchema } from "./validation.js";

interface RegisterBody {
  email: string;
  password: string;
  displayName: string;
  deviceId: string;
}
interface LoginBody {
  email: string;
  password: string;
  deviceId: string;
}

/** /v1/auth: register, login, refresh, logout, logout-all. */
export const authRoutes =
  (deps: AppDeps, requireAuth: RequireAuth): FastifyPluginAsync =>
  async (app) => {
    const now = deps.now ?? Date.now;

    app.post<{ Body: RegisterBody }>(
      "/register",
      {
        schema: {
          body: {
            type: "object",
            required: ["email", "password", "displayName", "deviceId"],
            properties: { email: emailSchema, password: passwordSchema, displayName: displayNameSchema, deviceId: deviceIdSchema },
          },
        },
      },
      async (request, reply) => {
        await enforceLimit(deps.limiter, `register:${request.ip}`, LIMITS_RATE.registerPerMinute, 60_000);
        const email = normalizeEmail(request.body.email);
        if (!email) throw new AppError(400, "invalid_email", "not an email address");
        const displayName = cleanDisplayName(request.body.displayName);
        if (!displayName) throw new AppError(400, "invalid_display_name", "display name is required");
        const { deviceId, password } = request.body;

        // Idempotency-Key (optional): the app sends one per submission, the same on every retry of it. A retry after
        // a lost 201 then gets the account it already created, instead of "email already in use".
        const key = idempotencyKey(request.headers["idempotency-key"]);
        const claimKey = key && `register:${key}`;
        const fingerprint = createHash("sha256").update(JSON.stringify([email, displayName, deviceId])).digest("base64url");
        if (claimKey) {
          const prior = await deps.idempotency.claim(claimKey, fingerprint, IDEMPOTENCY_TTL_S);
          if (prior) {
            if (prior.fingerprint !== fingerprint) {
              throw new AppError(422, "idempotency_key_reused", "this Idempotency-Key was used for a different request");
            }
            if (prior.state === "pending") {
              throw new AppError(409, "request_in_progress", "the first request with this Idempotency-Key is still running");
            }
            // The key alone must not hand out tokens: the replay has to know the password too.
            const user = await deps.stores.users.findById(prior.userId);
            if (!user || !(await deps.passwords.verify(password, user.passwordHash))) {
              throw new AppError(422, "idempotency_key_reused", "this Idempotency-Key was used for a different request");
            }
            // issue() replaces the session the first attempt created on this device, so nothing is left behind.
            return reply.code(201).send(await deps.tokens.issue(user, deviceId));
          }
        }

        let completed = false;
        try {
          const user = {
            id: uuidv7(),
            email,
            displayName,
            passwordHash: await deps.passwords.hash(password),
            tokenVersion: 0,
            createdAt: now(),
          };
          if ((await deps.stores.users.createUser(user)) === "email_taken") {
            throw new AppError(409, "email_taken", "an account with this email already exists");
          }
          const bundle = await deps.tokens.issue(user, deviceId);
          if (claimKey) {
            await deps.idempotency.complete(claimKey, fingerprint, user.id, IDEMPOTENCY_TTL_S);
            completed = true;
          }
          return reply.code(201).send(bundle);
        } finally {
          // A failed attempt must not block its retry behind "in progress" until the key expires.
          if (claimKey && !completed) await deps.idempotency.release(claimKey);
        }
      }
    );

    app.post<{ Body: LoginBody }>(
      "/login",
      {
        schema: {
          body: {
            type: "object",
            required: ["email", "password", "deviceId"],
            // No minLength on the password here: a wrong short password is just a wrong password.
            properties: { email: emailSchema, password: { type: "string", maxLength: 128 }, deviceId: deviceIdSchema },
          },
        },
      },
      async (request) => {
        const email = normalizeEmail(request.body.email) ?? request.body.email.trim().toLowerCase();
        await enforceLimit(deps.limiter, `login-ip:${request.ip}`, LIMITS_RATE.loginPerIpPerMinute, 60_000);
        await enforceLimit(deps.limiter, `login:${request.ip}:${email}`, LIMITS_RATE.loginPerMinute, 60_000);

        const user = await deps.stores.users.findByEmail(email);
        // Same work and the same answer whether the email is unknown or the password is wrong.
        const ok = await checkPassword(deps, email, request.body.password, user);
        if (!user || !ok) throw unauthorized("invalid_credentials", "wrong email or password");
        return deps.tokens.issue(user, request.body.deviceId);
      }
    );

    app.post<{ Body: { refreshToken: string } }>(
      "/refresh",
      {
        schema: {
          body: {
            type: "object",
            required: ["refreshToken"],
            properties: { refreshToken: { type: "string", minLength: 16, maxLength: 256 } },
          },
        },
      },
      async (request) => {
        // Keyed by the token (hashed), so one stuck client retrying in a loop doesn't lock out its whole network.
        const key = createHash("sha256").update(request.body.refreshToken).digest("base64url").slice(0, 22);
        await enforceLimit(deps.limiter, `refresh:${key}`, LIMITS_RATE.refreshPerMinute, 60_000);
        return deps.tokens.rotate(request.body.refreshToken);
      }
    );

    /** Signs out this device: its session ends, its push token is forgotten and its sockets close. */
    app.post<{ Body: { deviceId?: unknown } | undefined }>(
      "/logout",
      // The body is optional (no schema, so an empty POST is fine); the session already knows its device.
      { preHandler: requireAuth },
      async (request, reply) => {
        const { userId, sid } = request.auth!;
        const session = await deps.tokens.revoke(sid);
        const fromBody = request.body?.deviceId;
        const deviceId = typeof fromBody === "string" && fromBody.length <= 64 ? fromBody : session?.deviceId;
        if (deviceId) await deps.stores.devices.removeDevice(userId, deviceId);
        deps.hub.closeUser(userId, sid);
        return reply.code(204).send();
      }
    );

    /**
     * Signs out every device of the account, including access tokens already handed out, and forgets every push
     * registration, so no signed-out device keeps getting message text.
     */
    app.post("/logout-all", { preHandler: requireAuth }, async (request, reply) => {
      const { userId } = request.auth!;
      await deps.tokens.revokeAll(userId);
      await deps.stores.devices.removeAllForUser(userId);
      deps.hub.closeUser(userId);
      return reply.code(204).send();
    });

    /**
     * Changes the password. Every other device is signed out (sessions, already issued access tokens, push
     * registrations, sockets); this one gets new tokens in the answer. A wrong current password answers 403, not 401,
     * so the app doesn't take it for an expired session. Wrong passwords count against the account like logins.
     */
    app.post<{ Body: { currentPassword: string; newPassword: string; deviceId: string } }>(
      "/password",
      {
        preHandler: requireAuth,
        schema: {
          body: {
            type: "object",
            required: ["currentPassword", "newPassword", "deviceId"],
            properties: {
              currentPassword: { type: "string", maxLength: 128 },
              newPassword: passwordSchema,
              deviceId: deviceIdSchema,
            },
          },
        },
      },
      async (request) => {
        const { userId, sid } = request.auth!;
        const user = await deps.stores.users.findById(userId);
        if (!user) throw unauthorized("invalid_token");
        if (!(await checkPassword(deps, user.email, request.body.currentPassword, user))) {
          throw new AppError(403, "wrong_password", "the current password is wrong");
        }
        await deps.stores.users.updatePassword(userId, await deps.passwords.hash(request.body.newPassword));
        await deps.tokens.revokeAll(userId);
        const { deviceId } = request.body;
        const others = (await deps.stores.devices.forUsers([userId])).filter((d) => d.deviceId !== deviceId);
        await Promise.all(others.map((d) => deps.stores.devices.removeDevice(userId, d.deviceId)));
        deps.hub.closeUserExcept(userId, sid);
        // Re-read: revokeAll bumped the token version, which the new access token must carry.
        const updated = await deps.stores.users.findById(userId);
        return deps.tokens.issue(updated!, deviceId);
      }
    );

    // Exposed for symmetry with /v1/me; handy right after a refresh.
    app.get("/session", { preHandler: requireAuth }, async (request) => {
      const user = await deps.stores.users.findById(request.auth!.userId);
      if (!user) throw unauthorized("invalid_token");
      return { user: toPublicUser(user), sessionId: request.auth!.sid, accessExpiresAt: request.auth!.expiresAt };
    });
  };

/** How long a register Idempotency-Key is remembered: well past any client retry, short enough to stay small. */
const IDEMPOTENCY_TTL_S = 10 * 60;

/**
 * The request's Idempotency-Key, or undefined when it sent none. A malformed one is a client bug, so it fails loudly
 * instead of being ignored (which would quietly drop the protection).
 */
function idempotencyKey(header: string | string[] | undefined): string | undefined {
  if (header === undefined) return undefined;
  const value = Array.isArray(header) ? header[0] : header;
  if (!/^[A-Za-z0-9_-]{8,128}$/.test(value)) {
    throw new AppError(400, "invalid_idempotency_key", "Idempotency-Key must be 8-128 letters, digits, - or _");
  }
  return value;
}
