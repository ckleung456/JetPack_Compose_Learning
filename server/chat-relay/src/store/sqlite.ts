import { DatabaseSync } from "node:sqlite";
import { LIMITS, type MsgFrame, type RoomDto } from "../protocol.js";
import { trimSync } from "./sync.js";
import type {
  ChatStore,
  CreateUserResult,
  Device,
  DeviceStore,
  InsertResult,
  MembershipChange,
  RoomCursor,
  RoomSync,
  Stores,
  MissedRoom,
  SyncCursor,
  User,
  UserStore,
} from "./types.js";

/**
 * The local fallback store: one SQLite file through Node's built-in node:sqlite, used when DATABASE_URL isn't set.
 * Same logical schema as the Postgres one (migrations/001_init.sql) minus partitioning, which SQLite doesn't have and
 * a single-file demo doesn't need. node:sqlite is synchronous; the methods are async only to share the interfaces
 * with the Postgres store.
 *
 * Files created by version 1 of this server are upgraded in place (see [upgrade]).
 */
export class SqliteStores implements Stores, ChatStore, UserStore, DeviceStore {
  readonly kind = "sqlite" as const;
  readonly chat: ChatStore = this;
  readonly users: UserStore = this;
  readonly devices: DeviceStore = this;
  private db: DatabaseSync;

  /** [historyPerRoom]: only the newest messages are kept per room, like version 1. Postgres keeps everything. */
  constructor(path = ":memory:", private readonly historyPerRoom = 500) {
    this.db = new DatabaseSync(path);
    // Transactions start with BEGIN IMMEDIATE: they all write, and a deferred one that read first fails at once
    // ("database is locked") when another process wrote meanwhile, instead of waiting out busy_timeout.
    this.db.exec(`
      PRAGMA journal_mode = WAL;
      PRAGMA busy_timeout = 5000;
      CREATE TABLE IF NOT EXISTS rooms (
        room_id TEXT PRIMARY KEY, room_name TEXT NOT NULL, created_at INTEGER NOT NULL
      );
      CREATE TABLE IF NOT EXISTS members (
        user_id TEXT NOT NULL, room_id TEXT NOT NULL, PRIMARY KEY (user_id, room_id)
      );
      CREATE INDEX IF NOT EXISTS members_room ON members (room_id);
      CREATE TABLE IF NOT EXISTS messages (
        id TEXT PRIMARY KEY, room_id TEXT NOT NULL, sender_id TEXT NOT NULL, sender_name TEXT NOT NULL,
        text TEXT NOT NULL, sent_at INTEGER NOT NULL
      );
      CREATE INDEX IF NOT EXISTS messages_room_time ON messages (room_id, sent_at);
      CREATE TABLE IF NOT EXISTS users (
        id TEXT PRIMARY KEY, email TEXT NOT NULL, display_name TEXT NOT NULL, password_hash TEXT NOT NULL,
        token_version INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL
      );
      CREATE TABLE IF NOT EXISTS user_emails (email_lower TEXT PRIMARY KEY, user_id TEXT NOT NULL);
      CREATE TABLE IF NOT EXISTS deleted_users (user_id TEXT PRIMARY KEY, deleted_at INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS room_deleted_senders (
        room_id TEXT NOT NULL, user_id TEXT NOT NULL, PRIMARY KEY (room_id, user_id)
      );
    `);
    this.upgrade();
  }

  /** Version 1 files: add sequence numbers (backfilled in time order) and move devices to one row per install. */
  private upgrade(): void {
    const columns = (table: string) =>
      (this.db.prepare(`PRAGMA table_info(${table})`).all() as { name: string }[]).map((c) => c.name);

    this.db.exec("BEGIN IMMEDIATE");
    try {
      if (!columns("rooms").includes("last_seq")) {
        this.db.exec("ALTER TABLE rooms ADD COLUMN last_seq INTEGER NOT NULL DEFAULT 0");
      }
      if (!columns("rooms").includes("created_by")) {
        this.db.exec("ALTER TABLE rooms ADD COLUMN created_by TEXT");
      }
      if (!columns("messages").includes("seq")) {
        this.db.exec("ALTER TABLE messages ADD COLUMN seq INTEGER");
        // Number existing messages 1, 2, 3... per room in the order clients saw them.
        this.db.exec(`
          UPDATE messages SET seq = (
            SELECT COUNT(*) FROM messages m2
            WHERE m2.room_id = messages.room_id
              AND (m2.sent_at < messages.sent_at OR (m2.sent_at = messages.sent_at AND m2.id <= messages.id))
          );
          UPDATE rooms SET last_seq = COALESCE((SELECT MAX(seq) FROM messages m WHERE m.room_id = rooms.room_id), 0);
        `);
      }
      this.db.exec("CREATE UNIQUE INDEX IF NOT EXISTS messages_room_seq ON messages (room_id, seq)");

      const deviceColumns = columns("devices");
      if (deviceColumns.length > 0 && !deviceColumns.includes("device_id")) {
        // v1: one token per user id. Keep it as that user's "legacy" install.
        this.db.exec(`
          ALTER TABLE devices RENAME TO devices_v1;
          CREATE TABLE devices (
            user_id TEXT NOT NULL, device_id TEXT NOT NULL, provider TEXT NOT NULL, token TEXT NOT NULL,
            app_version TEXT, updated_at INTEGER NOT NULL, PRIMARY KEY (user_id, device_id)
          );
          INSERT INTO devices (user_id, device_id, provider, token, updated_at)
            SELECT user_id, 'legacy', provider, token, updated_at FROM devices_v1;
          DROP TABLE devices_v1;
        `);
      } else if (deviceColumns.length === 0) {
        this.db.exec(`
          CREATE TABLE devices (
            user_id TEXT NOT NULL, device_id TEXT NOT NULL, provider TEXT NOT NULL, token TEXT NOT NULL,
            app_version TEXT, updated_at INTEGER NOT NULL, PRIMARY KEY (user_id, device_id)
          );
        `);
      }
      this.db.exec("CREATE INDEX IF NOT EXISTS devices_token ON devices (token)");
      this.db.exec("COMMIT");
    } catch (e) {
      this.db.exec("ROLLBACK");
      throw e;
    }
  }

  // --- Stores ---

  async ping(): Promise<void> {
    this.db.prepare("SELECT 1").get();
  }

  async close(): Promise<void> {
    this.db.close();
  }

  // --- ChatStore ---

  async getRoom(roomId: string): Promise<RoomDto | undefined> {
    const row = this.db.prepare("SELECT room_id, room_name FROM rooms WHERE room_id = ?").get(roomId) as any;
    return row ? { roomId: row.room_id, roomName: row.room_name } : undefined;
  }

  async ensureRoom(room: RoomDto, now: number, createdBy?: string): Promise<boolean> {
    return this.ensureRoomSync(room, now, createdBy);
  }

  async roomCreatedBy(roomId: string): Promise<string | null | undefined> {
    const row = this.db.prepare("SELECT created_by FROM rooms WHERE room_id = ?").get(roomId) as { created_by: string | null } | undefined;
    return row ? row.created_by : undefined;
  }

  private ensureRoomSync(room: RoomDto, now: number, createdBy?: string): boolean {
    const r = this.db
      .prepare("INSERT OR IGNORE INTO rooms (room_id, room_name, created_at, created_by) VALUES (?, ?, ?, ?)")
      .run(room.roomId, room.roomName, now, createdBy ?? null);
    return Number(r.changes) > 0;
  }

  async searchRooms(query: string): Promise<RoomDto[]> {
    // Escape LIKE wildcards in the user's text.
    const pattern = `%${query.toLowerCase().replace(/[\\%_]/g, (c) => "\\" + c)}%`;
    const rows = this.db
      .prepare(
        `SELECT room_id, room_name FROM rooms WHERE room_id LIKE ? ESCAPE '\\'
         ORDER BY (room_id = ?) DESC, length(room_id), room_id LIMIT ?`
      )
      .all(pattern, query.toLowerCase(), LIMITS.searchResults) as any[];
    return rows.map((r) => ({ roomId: r.room_id, roomName: r.room_name }));
  }

  async addMember(userId: string, roomId: string): Promise<void> {
    this.db.prepare("INSERT OR IGNORE INTO members (user_id, room_id) VALUES (?, ?)").run(userId, roomId);
  }

  async removeMember(userId: string, roomId: string): Promise<void> {
    this.db.prepare("DELETE FROM members WHERE user_id = ? AND room_id = ?").run(userId, roomId);
  }

  async setMemberships(userId: string, rooms: RoomDto[], now: number): Promise<MembershipChange> {
    this.db.exec("BEGIN IMMEDIATE");
    try {
      const before = new Set(
        (this.db.prepare("SELECT room_id FROM members WHERE user_id = ?").all(userId) as any[]).map((r) => r.room_id as string)
      );
      const after = new Set(rooms.map((r) => r.roomId));
      this.db.prepare("DELETE FROM members WHERE user_id = ?").run(userId);
      for (const room of rooms) {
        this.ensureRoomSync(room, now);
        this.db.prepare("INSERT OR IGNORE INTO members (user_id, room_id) VALUES (?, ?)").run(userId, room.roomId);
      }
      this.db.exec("COMMIT");
      return {
        added: [...after].filter((r) => !before.has(r)),
        removed: [...before].filter((r) => !after.has(r)),
      };
    } catch (e) {
      this.db.exec("ROLLBACK");
      throw e;
    }
  }

  async isMember(userId: string, roomId: string): Promise<boolean> {
    return !!this.db.prepare("SELECT 1 FROM members WHERE user_id = ? AND room_id = ?").get(userId, roomId);
  }

  async membershipCount(userId: string): Promise<number> {
    const row = this.db.prepare("SELECT COUNT(*) AS n FROM members WHERE user_id = ?").get(userId) as { n: number };
    return Number(row.n);
  }

  async existingRooms(roomIds: string[]): Promise<Set<string>> {
    if (roomIds.length === 0) return new Set();
    const marks = roomIds.map(() => "?").join(",");
    const rows = this.db.prepare(`SELECT room_id FROM rooms WHERE room_id IN (${marks})`).all(...roomIds) as any[];
    return new Set(rows.map((r) => r.room_id as string));
  }

  async members(roomId: string): Promise<string[]> {
    return (this.db.prepare("SELECT user_id FROM members WHERE room_id = ?").all(roomId) as any[]).map((r) => r.user_id);
  }

  async lastSeq(roomId: string): Promise<number> {
    const row = this.db.prepare("SELECT last_seq FROM rooms WHERE room_id = ?").get(roomId) as any;
    return Number(row?.last_seq ?? 0);
  }

  async getMessage(roomId: string, id: string): Promise<MsgFrame | undefined> {
    const row = this.db
      .prepare(
        `SELECT m.*, r.room_name FROM messages m JOIN rooms r ON r.room_id = m.room_id
         WHERE m.room_id = ? AND m.id = ?`
      )
      .get(roomId, id) as any;
    return row ? toFrame(row) : undefined;
  }

  async insertMessage(m: MsgFrame): Promise<InsertResult> {
    // Client ids are globally unique here (the v1 primary key), which also covers the per-room rule Postgres uses.
    if (this.db.prepare("SELECT 1 FROM messages WHERE id = ?").get(m.id)) return "duplicate_id";
    if (this.db.prepare("SELECT 1 FROM messages WHERE room_id = ? AND seq = ?").get(m.roomId, m.seq)) {
      return "seq_conflict";
    }
    this.db.exec("BEGIN IMMEDIATE");
    try {
      this.db
        .prepare(
          "INSERT INTO messages (id, room_id, seq, sender_id, sender_name, text, sent_at) VALUES (?, ?, ?, ?, ?, ?, ?)"
        )
        .run(m.id, m.roomId, m.seq, m.senderId, m.senderName, m.text, m.sentAt);
      // The database keeps the final sequence value, so the counter can be reseeded if Redis loses it.
      this.db.prepare("UPDATE rooms SET last_seq = MAX(last_seq, ?) WHERE room_id = ?").run(m.seq, m.roomId);
      // Keep only the newest [historyPerRoom] messages per room.
      this.db
        .prepare("DELETE FROM messages WHERE room_id = ? AND seq <= ?")
        .run(m.roomId, m.seq - this.historyPerRoom);
      this.db.exec("COMMIT");
      return "ok";
    } catch (e) {
      this.db.exec("ROLLBACK");
      throw e;
    }
  }

  async messagesSince(roomId: string, cursor: SyncCursor, limit: number = LIMITS.syncMessagesPerRoom): Promise<MsgFrame[]> {
    const [column, value] = "sinceSeq" in cursor ? ["seq", cursor.sinceSeq] : ["sent_at", cursor.since];
    const rows = this.db
      .prepare(
        `SELECT m.*, r.room_name FROM messages m JOIN rooms r ON r.room_id = m.room_id
         WHERE m.room_id = ? AND m.${column} > ? ORDER BY m.seq DESC LIMIT ?`
      )
      .all(roomId, value, limit) as any[];
    return rows.reverse().map(toFrame);
  }

  /** One room at a time: SQLite is local and synchronous, so round trips cost nothing. */
  async syncRooms(userId: string, cursors: RoomCursor[], limit: number): Promise<RoomSync[]> {
    const result: RoomSync[] = [];
    for (const c of cursors) {
      if (!(await this.isMember(userId, c.roomId))) continue;
      const lastSeq = await this.lastSeq(c.roomId);
      const nothingNew = "sinceSeq" in c && lastSeq <= c.sinceSeq;
      const messages = nothingNew ? [] : await this.messagesSince(c.roomId, c, limit + 1);
      result.push(trimSync({ roomId: c.roomId, lastSeq, messages, truncated: false }, limit));
    }
    return result;
  }

  async messagesBefore(roomId: string, beforeSeq: number, limit: number): Promise<MsgFrame[]> {
    const rows = this.db
      .prepare(
        `SELECT m.*, r.room_name FROM messages m JOIN rooms r ON r.room_id = m.room_id
         WHERE m.room_id = ? AND m.seq < ? ORDER BY m.seq DESC LIMIT ?`
      )
      .all(roomId, beforeSeq, limit) as any[];
    return rows.reverse().map(toFrame);
  }

  async deletedAmong(userIds: string[]): Promise<Set<string>> {
    if (userIds.length === 0) return new Set();
    const marks = userIds.map(() => "?").join(",");
    const rows = this.db.prepare(`SELECT user_id FROM deleted_users WHERE user_id IN (${marks})`).all(...userIds) as any[];
    return new Set(rows.map((r) => r.user_id as string));
  }

  async missedSince(userIds: string[], sinceMs: number, limit: number): Promise<MissedRoom[]> {
    const result = new Map<string, MissedRoom>();
    // Bound parameters per statement are limited; a few hundred users at a time stays well below.
    for (let i = 0; i < userIds.length; i += 400) {
      const users = userIds.slice(i, i + 400);
      const marks = users.map(() => "?").join(",");
      const rows = this.db
        .prepare(
          `SELECT mb.user_id, m.room_id, m.seq FROM (
             SELECT room_id, seq, ROW_NUMBER() OVER (PARTITION BY room_id ORDER BY seq) AS n
             FROM messages
             WHERE sent_at >= ? AND seq IS NOT NULL AND room_id IN (SELECT room_id FROM members WHERE user_id IN (${marks}))
           ) m JOIN members mb ON mb.room_id = m.room_id AND mb.user_id IN (${marks})
           WHERE m.n <= ? ORDER BY m.room_id, m.seq`
        )
        .all(sinceMs, ...users, ...users, limit) as any[];
      for (const r of rows) {
        const key = `${r.user_id}\u0000${r.room_id}`;
        if (!result.has(key)) result.set(key, { userId: r.user_id, roomId: r.room_id, seqs: [] });
        result.get(key)!.seqs.push(Number(r.seq));
      }
    }
    return [...result.values()];
  }

  async deletedSendersIn(roomIds: string[]): Promise<Map<string, string[]>> {
    const result = new Map<string, string[]>();
    if (roomIds.length === 0) return result;
    const marks = roomIds.map(() => "?").join(",");
    const rows = this.db
      .prepare(`SELECT room_id, user_id FROM room_deleted_senders WHERE room_id IN (${marks})`)
      .all(...roomIds) as any[];
    for (const r of rows) result.set(r.room_id, [...(result.get(r.room_id) ?? []), r.user_id]);
    return result;
  }

  // --- UserStore ---

  async createUser(user: User): Promise<CreateUserResult> {
    this.db.exec("BEGIN IMMEDIATE");
    try {
      const claimed = this.db
        .prepare("INSERT OR IGNORE INTO user_emails (email_lower, user_id) VALUES (?, ?)")
        .run(user.email.toLowerCase(), user.id);
      if (Number(claimed.changes) === 0) {
        this.db.exec("ROLLBACK");
        return "email_taken";
      }
      this.db
        .prepare(
          `INSERT INTO users (id, email, display_name, password_hash, token_version, created_at)
           VALUES (?, ?, ?, ?, ?, ?)`
        )
        .run(user.id, user.email, user.displayName, user.passwordHash, user.tokenVersion, user.createdAt);
      this.db.exec("COMMIT");
      return "created";
    } catch (e) {
      this.db.exec("ROLLBACK");
      throw e;
    }
  }

  async findByEmail(emailLower: string): Promise<User | undefined> {
    const row = this.db
      .prepare("SELECT u.* FROM user_emails e JOIN users u ON u.id = e.user_id WHERE e.email_lower = ?")
      .get(emailLower) as any;
    return row ? toUser(row) : undefined;
  }

  async findById(id: string): Promise<User | undefined> {
    const row = this.db.prepare("SELECT * FROM users WHERE id = ?").get(id) as any;
    return row ? toUser(row) : undefined;
  }

  async updateDisplayName(id: string, displayName: string): Promise<User | undefined> {
    this.db.prepare("UPDATE users SET display_name = ? WHERE id = ?").run(displayName, id);
    return this.findById(id);
  }

  async bumpTokenVersion(id: string): Promise<number> {
    this.db.prepare("UPDATE users SET token_version = token_version + 1 WHERE id = ?").run(id);
    return (await this.findById(id))?.tokenVersion ?? 0;
  }

  async updatePassword(id: string, passwordHash: string): Promise<void> {
    this.db.prepare("UPDATE users SET password_hash = ? WHERE id = ?").run(passwordHash, id);
  }

  async deleteUser(id: string, now: number): Promise<string[]> {
    this.db.exec("BEGIN IMMEDIATE");
    try {
      const rooms = (this.db.prepare("SELECT room_id FROM members WHERE user_id = ?").all(id) as any[]).map(
        (r) => r.room_id as string
      );
      this.db.prepare("INSERT OR IGNORE INTO deleted_users (user_id, deleted_at) VALUES (?, ?)").run(id, now);
      const remember = this.db.prepare("INSERT OR IGNORE INTO room_deleted_senders (room_id, user_id) VALUES (?, ?)");
      for (const room of rooms) remember.run(room, id);
      this.db.prepare("DELETE FROM members WHERE user_id = ?").run(id);
      this.db.prepare("DELETE FROM devices WHERE user_id = ?").run(id);
      this.db.prepare("DELETE FROM user_emails WHERE user_id = ?").run(id);
      this.db.prepare("DELETE FROM users WHERE id = ?").run(id);
      this.db.exec("COMMIT");
      return rooms;
    } catch (e) {
      this.db.exec("ROLLBACK");
      throw e;
    }
  }

  // --- DeviceStore ---

  async upsertDevice(device: Device, appVersion: string | undefined, now: number): Promise<void> {
    this.db.exec("BEGIN IMMEDIATE");
    try {
      // A token belongs to one install: drop it from any other account that used this phone before.
      this.db
        .prepare("DELETE FROM devices WHERE token = ? AND NOT (user_id = ? AND device_id = ?)")
        .run(device.token, device.userId, device.deviceId);
      this.db
        .prepare(
          `INSERT INTO devices (user_id, device_id, provider, token, app_version, updated_at) VALUES (?, ?, ?, ?, ?, ?)
           ON CONFLICT (user_id, device_id) DO UPDATE SET provider = excluded.provider, token = excluded.token,
             app_version = excluded.app_version, updated_at = excluded.updated_at`
        )
        .run(device.userId, device.deviceId, device.provider, device.token, appVersion ?? null, now);
      this.db.exec("COMMIT");
    } catch (e) {
      this.db.exec("ROLLBACK");
      throw e;
    }
  }

  async forUsers(userIds: string[]): Promise<Device[]> {
    if (userIds.length === 0) return [];
    const marks = userIds.map(() => "?").join(",");
    const rows = this.db
      .prepare(`SELECT user_id, device_id, provider, token FROM devices WHERE user_id IN (${marks})`)
      .all(...userIds) as any[];
    return rows.map((r) => ({ userId: r.user_id, deviceId: r.device_id, provider: r.provider, token: r.token }));
  }

  async removeDevice(userId: string, deviceId: string): Promise<void> {
    this.db.prepare("DELETE FROM devices WHERE user_id = ? AND device_id = ?").run(userId, deviceId);
  }

  async removeAllForUser(userId: string): Promise<void> {
    this.db.prepare("DELETE FROM devices WHERE user_id = ?").run(userId);
  }

  async removeToken(userId: string, token: string): Promise<void> {
    this.db.prepare("DELETE FROM devices WHERE user_id = ? AND token = ?").run(userId, token);
  }
}

function toFrame(row: any): MsgFrame {
  return {
    type: "msg",
    id: row.id,
    roomId: row.room_id,
    roomName: row.room_name ?? row.room_id,
    senderId: row.sender_id,
    senderName: row.sender_name,
    text: row.text,
    sentAt: Number(row.sent_at),
    seq: Number(row.seq),
  };
}

function toUser(row: any): User {
  return {
    id: row.id,
    email: row.email,
    displayName: row.display_name,
    passwordHash: row.password_hash,
    tokenVersion: Number(row.token_version),
    createdAt: Number(row.created_at),
  };
}
