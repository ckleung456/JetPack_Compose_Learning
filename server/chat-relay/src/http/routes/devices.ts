import type { FastifyPluginAsync } from "fastify";
import { PUSH_PROVIDERS, type PushProviderName } from "../../protocol.js";
import type { AppDeps, RequireAuth } from "../app.js";
import { deviceIdSchema } from "./validation.js";

interface DeviceBody {
  provider: PushProviderName;
  token: string;
  appVersion?: string;
}

/**
 * /v1/devices/{deviceId}: where to push for one install of the app. The app calls PUT whenever it is signed in and
 * its vendor token (FCM / HMS / JPush) is new or changed, and DELETE when it signs out.
 */
export const deviceRoutes =
  (deps: AppDeps, requireAuth: RequireAuth): FastifyPluginAsync =>
  async (app) => {
    const now = deps.now ?? Date.now;
    app.addHook("preHandler", requireAuth);

    app.put<{ Params: { deviceId: string }; Body: DeviceBody }>(
      "/:deviceId",
      {
        schema: {
          params: { type: "object", required: ["deviceId"], properties: { deviceId: deviceIdSchema } },
          body: {
            type: "object",
            required: ["provider", "token"],
            properties: {
              provider: { type: "string", enum: [...PUSH_PROVIDERS] },
              token: { type: "string", minLength: 1, maxLength: 4096 },
              appVersion: { type: "string", maxLength: 32 },
            },
          },
        },
      },
      async (request, reply) => {
        await deps.stores.devices.upsertDevice(
          {
            userId: request.auth!.userId,
            deviceId: request.params.deviceId,
            provider: request.body.provider,
            token: request.body.token,
          },
          request.body.appVersion,
          now()
        );
        return reply.code(204).send();
      }
    );

    app.delete<{ Params: { deviceId: string } }>(
      "/:deviceId",
      { schema: { params: { type: "object", required: ["deviceId"], properties: { deviceId: deviceIdSchema } } } },
      async (request, reply) => {
        await deps.stores.devices.removeDevice(request.auth!.userId, request.params.deviceId);
        return reply.code(204).send();
      }
    );
  };
