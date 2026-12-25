import type { RoomSync } from "./types.js";

/**
 * Finishes one room of a sync whose messages were fetched with [limit] + 1 rows: oldest first, at most [limit] (the
 * newest), and [RoomSync.truncated] set when the extra row came back.
 */
export function trimSync(room: RoomSync, limit: number): RoomSync {
  const newestFirst = [...room.messages].sort((a, b) => b.seq - a.seq);
  return {
    ...room,
    messages: newestFirst.slice(0, limit).reverse(),
    truncated: room.truncated || newestFirst.length > limit,
  };
}
