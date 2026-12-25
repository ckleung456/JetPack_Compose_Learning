/**
 *   npm run db:migrate [-- --messages 64 --room-members 32 --users 16 --rooms 16 --devices 16]
 *
 * Applies the schema and creates the hash partitions in the database at DATABASE_URL. Idempotent.
 */
import { parseArgs } from "node:util";
import { connectPostgres } from "../infra/postgres.js";
import { DEFAULT_PARTITIONS, migrate } from "./migrate.js";

const { values } = parseArgs({
  options: {
    users: { type: "string" },
    rooms: { type: "string" },
    "room-members": { type: "string" },
    messages: { type: "string" },
    devices: { type: "string" },
  },
});
const count = (v: string | undefined, fallback: number) => {
  const n = Number(v);
  if (v === undefined) return fallback;
  if (!Number.isInteger(n) || n < 1 || n > 1024) throw new Error(`partition count must be 1..1024, got ${v}`);
  return n;
};

const url = process.env.DATABASE_URL;
if (!url) {
  console.error("DATABASE_URL is not set. (Without it the server uses SQLite, which needs no migration.)");
  process.exit(1);
}
const pool = await connectPostgres(url, true);
try {
  await migrate(pool!, {
    users: count(values.users, DEFAULT_PARTITIONS.users),
    rooms: count(values.rooms, DEFAULT_PARTITIONS.rooms),
    room_members: count(values["room-members"], DEFAULT_PARTITIONS.room_members),
    messages: count(values.messages, DEFAULT_PARTITIONS.messages),
    devices: count(values.devices, DEFAULT_PARTITIONS.devices),
  });
  console.log("database is up to date");
} finally {
  await pool!.end();
}
