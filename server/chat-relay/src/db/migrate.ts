import { readFile, readdir } from "node:fs/promises";
import type { PgPool } from "../infra/postgres.js";

/** Hash partitions per table. The defaults match the comment in migrations/001_init.sql. */
export const DEFAULT_PARTITIONS = {
  users: 16,
  rooms: 16,
  room_members: 32,
  messages: 64,
  devices: 16,
} as const;
export type PartitionCounts = Record<keyof typeof DEFAULT_PARTITIONS, number>;

const MIGRATIONS_DIR = new URL("../../migrations/", import.meta.url);
/** Any constant: makes concurrent migrators (several instances starting at once) wait for each other. */
const LOCK_ID = 727_001;

/**
 * Applies migrations/*.sql in name order, each once (tracked in schema_migrations), then creates any missing hash
 * partitions. Safe to run repeatedly and from several processes.
 */
export async function migrate(pool: PgPool, counts: PartitionCounts = DEFAULT_PARTITIONS, log = console.log): Promise<void> {
  const client = await pool.connect();
  try {
    await client.query("SELECT pg_advisory_lock($1)", [LOCK_ID]);
    await client.query(
      "CREATE TABLE IF NOT EXISTS schema_migrations (name text PRIMARY KEY, applied_at timestamptz NOT NULL DEFAULT now())"
    );
    const applied = new Set(
      (await client.query<{ name: string }>("SELECT name FROM schema_migrations")).rows.map((r) => r.name)
    );
    const files = (await readdir(MIGRATIONS_DIR)).filter((f) => f.endsWith(".sql")).sort();
    for (const file of files) {
      if (applied.has(file)) continue;
      const sql = await readFile(new URL(file, MIGRATIONS_DIR), "utf8");
      await client.query("BEGIN");
      try {
        await client.query(sql);
        await client.query("INSERT INTO schema_migrations (name) VALUES ($1)", [file]);
        await client.query("COMMIT");
        log(`applied ${file}`);
      } catch (e) {
        await client.query("ROLLBACK");
        throw new Error(`migration ${file} failed: ${(e as Error).message}`);
      }
    }

    for (const [table, modulus] of Object.entries(counts)) {
      const existing = Number(
        (
          await client.query<{ n: string }>(
            "SELECT count(*) AS n FROM pg_inherits WHERE inhparent = $1::regclass",
            [table]
          )
        ).rows[0].n
      );
      if (existing > 0 && existing !== modulus) {
        // A hash modulus is fixed once rows are routed by it. Changing it means a new table and a data copy.
        log(`${table}: has ${existing} partitions, not ${modulus}; leaving it as is`);
        continue;
      }
      for (let i = 0; i < modulus; i++) {
        await client.query(
          `CREATE TABLE IF NOT EXISTS ${table}_p${i} PARTITION OF ${table} FOR VALUES WITH (MODULUS ${modulus}, REMAINDER ${i})`
        );
      }
      if (existing === 0) log(`${table}: created ${modulus} hash partitions`);
    }
  } finally {
    await client.query("SELECT pg_advisory_unlock($1)", [LOCK_ID]).catch(() => {});
    client.release();
  }
}

/** Whether migrate() has run (used at startup in production, where the server doesn't migrate by itself). */
export async function isMigrated(pool: PgPool): Promise<boolean> {
  const r = await pool.query<{ ok: boolean }>(
    "SELECT to_regclass('schema_migrations') IS NOT NULL AND to_regclass('messages_p0') IS NOT NULL AS ok"
  );
  return r.rows[0]?.ok === true;
}
