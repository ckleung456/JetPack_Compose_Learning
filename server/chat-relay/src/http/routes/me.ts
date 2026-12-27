import type { FastifyPluginAsync } from "fastify";
import { toPublicUser } from "../../auth/tokens.js";
import { AppError, unauthorized } from "../../util/errors.js";
import { checkPassword, type AppDeps, type RequireAuth } from "../app.js";
import { cleanDisplayName, displayNameSchema } from "./validation.js";

/** /v1/me: the signed-in account. */
export const meRoutes =
  (deps: AppDeps, requireAuth: RequireAuth): FastifyPluginAsync =>
  async (app) => {
    app.addHook("preHandler", requireAuth);

    app.get("/", async (request) => {
      const user = await deps.stores.users.findById(request.auth!.userId);
      if (!user) throw unauthorized("invalid_token");
      return toPublicUser(user);
    });

    /** Changes the name others see in chat. New messages use it; already sent ones keep the old one. */
    app.patch<{ Body: { displayName: string } }>(
      "/",
      {
        schema: {
          body: { type: "object", required: ["displayName"], properties: { displayName: displayNameSchema } },
        },
      },
      async (request) => {
        const displayName = cleanDisplayName(request.body.displayName);
        if (!displayName) throw new AppError(400, "invalid_display_name", "display name is required");
        const user = await deps.stores.users.updateDisplayName(request.auth!.userId, displayName);
        if (!user) throw unauthorized("invalid_token");
        deps.hub.renameUser(user.id, user.displayName);
        return toPublicUser(user);
      }
    );

    /**
     * Deletes the account, after checking its password (403 when wrong; wrong passwords count like logins). Every
     * device is signed out; the email can be registered again. Messages already sent stay in their rooms under the
     * name they were sent with, and the app shows "Deleted user" with them.
     */
    app.delete<{ Body: { password: string } }>(
      "/",
      {
        schema: {
          body: { type: "object", required: ["password"], properties: { password: { type: "string", maxLength: 128 } } },
        },
      },
      async (request, reply) => {
        const { userId } = request.auth!;
        const user = await deps.stores.users.findById(userId);
        if (!user) throw unauthorized("invalid_token");
        if (!(await checkPassword(deps, user.email, request.body.password, user))) {
          throw new AppError(403, "wrong_password", "the password is wrong");
        }
        // Tokens first, so nothing already issued works while the rows go.
        await deps.tokens.revokeAll(userId);
        const rooms = await deps.stores.users.deleteUser(userId, (deps.now ?? Date.now)());
        await deps.hub.userDeleted(userId, rooms);
        return reply.code(204).send();
      }
    );
  };
