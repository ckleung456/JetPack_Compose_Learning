import type { FastifyPluginAsync } from "fastify";
import { toPublicUser } from "../../auth/tokens.js";
import { AppError, unauthorized } from "../../util/errors.js";
import type { AppDeps, RequireAuth } from "../app.js";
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
  };
