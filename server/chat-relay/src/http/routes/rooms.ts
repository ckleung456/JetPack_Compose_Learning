import type { FastifyPluginAsync } from "fastify";
import { LIMITS, toRoomId } from "../../protocol.js";
import { LIMITS_RATE } from "../../ratelimit/index.js";
import { RoomLimitError } from "../../hub.js";
import { AppError } from "../../util/errors.js";
import { enforceLimit, type AppDeps, type RequireAuth } from "../app.js";

const roomIdSchema = { type: "string", minLength: 1, maxLength: LIMITS.roomNameLength } as const;

/**
 * /v1/rooms/{roomId}/membership: joins (PUT) and leaves (DELETE) over REST, the same as the socket's `join` and
 * `leave`. The app uses them to finish a join or leave that didn't reach the server while it was in the background,
 * without opening a socket. Both are idempotent: a retry answers the same.
 */
export const roomRoutes =
  (deps: AppDeps, requireAuth: RequireAuth): FastifyPluginAsync =>
  async (app) => {
    app.addHook("preHandler", requireAuth);
    app.addHook("preHandler", async (request) => {
      await enforceLimit(deps.limiter, `membership:${request.auth!.userId}`, LIMITS_RATE.membershipPerMinute, 60_000);
    });

    /** Joins the room (creating it if it doesn't exist yet, as the socket's join does); answers the stored room. */
    app.put<{ Params: { roomId: string }; Body: { roomName: string } }>(
      "/:roomId/membership",
      {
        schema: {
          params: { type: "object", required: ["roomId"], properties: { roomId: roomIdSchema } },
          body: { type: "object", required: ["roomName"], properties: { roomName: roomIdSchema } },
        },
      },
      async (request) => {
        const { roomId } = request.params;
        // The name is the room's id, so they must agree (same rule as the socket's join).
        if (toRoomId(request.body.roomName) !== roomId) {
          throw new AppError(400, "invalid_room", "roomName doesn't match roomId");
        }
        try {
          const room = await deps.hub.joinRoom(request.auth!.userId, { roomId, roomName: request.body.roomName });
          return { room };
        } catch (e) {
          if (!(e instanceof RoomLimitError)) throw e;
          // Too many new rooms this hour: retry later. In too many rooms: retrying won't help until the user leaves one.
          if (e.code === "rate_limited") {
            throw new AppError(429, "rate_limited", "too many new rooms", {
              "Retry-After": String(Math.max(1, Math.ceil(e.retryAfterMs / 1000))),
            });
          }
          throw new AppError(409, "too_many_rooms", `already in ${LIMITS.membershipsPerUser} rooms`);
        }
      }
    );

    /** Leaves the room. */
    app.delete<{ Params: { roomId: string } }>(
      "/:roomId/membership",
      { schema: { params: { type: "object", required: ["roomId"], properties: { roomId: roomIdSchema } } } },
      async (request, reply) => {
        await deps.hub.leaveRoom(request.auth!.userId, request.params.roomId);
        return reply.code(204).send();
      }
    );
  };
