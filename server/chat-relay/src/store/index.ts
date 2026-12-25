import { mkdirSync } from "node:fs";
import { dirname } from "node:path";
import type { Config } from "../config.js";
import { isMigrated, migrate } from "../db/migrate.js";
import { connectPostgres } from "../infra/postgres.js";
import { PostgresStores } from "./postgres.js";
import { SqliteStores } from "./sqlite.js";
import type { Stores } from "./types.js";

export type { Stores } from "./types.js";

/**
 * Postgres when DATABASE_URL works, else the original local SQLite file. In development the schema is migrated on
 * startup for convenience; in production `npm run db:migrate` is a separate deploy step and startup only checks it.
 */
export async function createStores(config: Config): Promise<Stores> {
  const pool = await connectPostgres(config.databaseUrl, config.production);
  if (pool) {
    if (config.production) {
      if (!(await isMigrated(pool))) throw new Error("database is not migrated: run `npm run db:migrate:prod` first");
    } else {
      await migrate(pool, undefined, (line) => console.log(`db: ${line}`));
    }
    return new PostgresStores(pool);
  }
  if (config.dbPath !== ":memory:") mkdirSync(dirname(config.dbPath), { recursive: true });
  return new SqliteStores(config.dbPath);
}
