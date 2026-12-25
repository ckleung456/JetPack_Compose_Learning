import { tryImport } from "./optional.js";

/** The slice of node-postgres (`pg`) this server uses. */
export interface PgQueryable {
  query<R = any>(text: string, params?: unknown[]): Promise<{ rows: R[]; rowCount: number | null }>;
}
export interface PgClient extends PgQueryable {
  release(): void;
}
export interface PgPool extends PgQueryable {
  connect(): Promise<PgClient>;
  end(): Promise<void>;
}

interface PgModule {
  Pool: new (options: { connectionString: string; max?: number; idleTimeoutMillis?: number }) => PgPool;
}

/**
 * A connected pool when DATABASE_URL is set, `pg` is installed and the database answers; otherwise null, and the
 * caller falls back to SQLite. In production a configured-but-unreachable database is an error, not a fallback:
 * silently writing to a local file there would lose data.
 */
export async function connectPostgres(url: string | undefined, production: boolean): Promise<PgPool | null> {
  if (!url) return null;
  const mod = await tryImport<{ default?: PgModule } & Partial<PgModule>>("pg");
  const Pool = mod?.default?.Pool ?? mod?.Pool;
  if (!Pool) {
    if (production) throw new Error("DATABASE_URL is set but the 'pg' package is not installed");
    console.warn("DATABASE_URL is set but 'pg' is not installed; falling back to SQLite");
    return null;
  }
  const pool = new Pool({ connectionString: url, max: 20, idleTimeoutMillis: 30_000 });
  try {
    await pool.query("SELECT 1");
    return pool;
  } catch (e) {
    await pool.end().catch(() => {});
    if (production) throw e;
    console.warn(`Postgres unreachable (${(e as Error).message}); falling back to SQLite`);
    return null;
  }
}

/** Runs [work] in a transaction on one pooled connection. */
export async function withTransaction<T>(pool: PgPool, work: (client: PgClient) => Promise<T>): Promise<T> {
  const client = await pool.connect();
  try {
    await client.query("BEGIN");
    const result = await work(client);
    await client.query("COMMIT");
    return result;
  } catch (e) {
    await client.query("ROLLBACK").catch(() => {});
    throw e;
  } finally {
    client.release();
  }
}

/** Postgres unique_violation. */
export const isUniqueViolation = (e: unknown): e is { code: string; detail?: string } =>
  typeof e === "object" && e !== null && (e as { code?: string }).code === "23505";
