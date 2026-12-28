import { isUniqueViolation, withTransaction, type PgPool } from "../infra/postgres.js";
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
 * The production store: Postgres with the hash-partitioned schema in migrations/001_init.sql. Every hot query
 * filters on its table's partition key (room_id, or id/user_id), so the planner prunes it to one partition.
 */
export class PostgresStores implements Stores {
  readonly kind = "postgres" as const;
  readonly chat: ChatStore;
  readonly users: UserStore;
  readonly devices: DeviceStore;

  constructor(private readonly pool: PgPool) {
    this.chat = new PgChatStore(pool);
    this.users = new PgUserStore(pool);
    this.devices = new PgDeviceStore(pool);
  }

  async ping(): Promise<void> {
    await this.pool.query("SELECT 1");
  }

  async close(): Promise<void> {
    await this.pool.end();
  }
}

class PgChatStore implements ChatStore {
  constructor(private readonly pool: PgPool) {}

  async getRoom(roomId: string): Promise<RoomDto | undefined> {
    const { rows } = await this.pool.query("SELECT room_id, room_name FROM rooms WHERE room_id = $1", [roomId]);
    return rows[0] ? { roomId: rows[0].room_id, roomName: rows[0].room_name } : undefined;
  }

  async ensureRoom(room: RoomDto, now: number, createdBy?: string): Promise<boolean> {
    const r = await this.pool.query(
      `INSERT INTO rooms (room_id, room_name, created_at, created_by) VALUES ($1, $2, $3, $4)
       ON CONFLICT (room_id) DO NOTHING`,
      [room.roomId, room.roomName, now, createdBy ?? null]
    );
    return (r.rowCount ?? 0) > 0;
  }

  async roomCreatedBy(roomId: string): Promise<string | null | undefined> {
    const { rows } = await this.pool.query("SELECT created_by FROM rooms WHERE room_id = $1", [roomId]);
    return rows[0] ? rows[0].created_by : undefined;
  }

  /**
   * Substring search over every rooms partition. Fine for a demo-sized directory; at scale add a trigram index
   * (CREATE EXTENSION pg_trgm; CREATE INDEX ... USING gin (room_id gin_trgm_ops)) or a search service.
   */
  async searchRooms(query: string): Promise<RoomDto[]> {
    const q = query.toLowerCase();
    const pattern = `%${q.replace(/[\\%_]/g, (c) => "\\" + c)}%`;
    const { rows } = await this.pool.query(
      `SELECT room_id, room_name FROM rooms WHERE room_id LIKE $1 ESCAPE '\\'
       ORDER BY (room_id = $2) DESC, length(room_id), room_id LIMIT $3`,
      [pattern, q, LIMITS.searchResults]
    );
    return rows.map((r) => ({ roomId: r.room_id, roomName: r.room_name }));
  }

  async addMember(userId: string, roomId: string, now: number): Promise<void> {
    await this.pool.query(
      "INSERT INTO room_members (room_id, user_id, joined_at) VALUES ($1, $2, $3) ON CONFLICT DO NOTHING",
      [roomId, userId, now]
    );
  }

  async removeMember(userId: string, roomId: string): Promise<void> {
    await this.pool.query("DELETE FROM room_members WHERE room_id = $1 AND user_id = $2", [roomId, userId]);
  }

  async setMemberships(userId: string, rooms: RoomDto[], now: number): Promise<MembershipChange> {
    return withTransaction(this.pool, async (tx) => {
      const keep = rooms.map((r) => r.roomId);
      // Only touch what changed: rooms the app no longer lists are left, the rest are (re)inserted.
      const removed = await tx.query(
        "DELETE FROM room_members WHERE user_id = $1 AND NOT (room_id = ANY($2::text[])) RETURNING room_id",
        [userId, keep]
      );
      const change = { added: [] as string[], removed: removed.rows.map((r) => r.room_id as string) };
      if (rooms.length === 0) return change;
      await tx.query(
        `INSERT INTO rooms (room_id, room_name, created_at)
         SELECT * FROM unnest($1::text[], $2::text[], array_fill($3::bigint, ARRAY[$4::int]))
         ON CONFLICT (room_id) DO NOTHING`,
        [keep, rooms.map((r) => r.roomName), now, rooms.length]
      );
      const added = await tx.query(
        `INSERT INTO room_members (room_id, user_id, joined_at)
         SELECT unnest($1::text[]), $2, $3 ON CONFLICT DO NOTHING RETURNING room_id`,
        [keep, userId, now]
      );
      change.added = added.rows.map((r) => r.room_id as string);
      return change;
    });
  }

  async isMember(userId: string, roomId: string): Promise<boolean> {
    const { rows } = await this.pool.query("SELECT 1 FROM room_members WHERE room_id = $1 AND user_id = $2", [
      roomId,
      userId,
    ]);
    return rows.length > 0;
  }

  async membershipCount(userId: string): Promise<number> {
    const { rows } = await this.pool.query("SELECT count(*) AS n FROM room_members WHERE user_id = $1", [userId]);
    return Number(rows[0].n);
  }

  async existingRooms(roomIds: string[]): Promise<Set<string>> {
    if (roomIds.length === 0) return new Set();
    const { rows } = await this.pool.query("SELECT room_id FROM rooms WHERE room_id = ANY($1::text[])", [roomIds]);
    return new Set(rows.map((r) => r.room_id as string));
  }

  async members(roomId: string): Promise<string[]> {
    const { rows } = await this.pool.query("SELECT user_id FROM room_members WHERE room_id = $1", [roomId]);
    return rows.map((r) => r.user_id);
  }

  async lastSeq(roomId: string): Promise<number> {
    const { rows } = await this.pool.query("SELECT last_seq FROM rooms WHERE room_id = $1", [roomId]);
    return Number(rows[0]?.last_seq ?? 0);
  }

  async getMessage(roomId: string, id: string): Promise<MsgFrame | undefined> {
    const { rows } = await this.pool.query(
      `SELECT m.*, r.room_name FROM messages m JOIN rooms r ON r.room_id = m.room_id
       WHERE m.room_id = $1 AND m.client_msg_id = $2`,
      [roomId, id]
    );
    return rows[0] ? toFrame(rows[0]) : undefined;
  }

  async insertMessage(m: MsgFrame): Promise<InsertResult> {
    try {
      return await withTransaction(this.pool, async (tx) => {
        const r = await tx.query(
          `INSERT INTO messages (room_id, seq, client_msg_id, sender_id, sender_name, text, sent_at)
           VALUES ($1, $2, $3, $4, $5, $6, $7)
           ON CONFLICT (room_id, client_msg_id) DO NOTHING`,
          [m.roomId, m.seq, m.id, m.senderId, m.senderName, m.text, m.sentAt]
        );
        if ((r.rowCount ?? 0) === 0) return "duplicate_id" as const;
        // The database keeps the final sequence value, so the Redis counter can be reseeded from it.
        await tx.query("UPDATE rooms SET last_seq = GREATEST(last_seq, $2) WHERE room_id = $1", [m.roomId, m.seq]);
        return "ok" as const;
      });
    } catch (e) {
      // (room_id, seq) taken: the counter fell behind the database (e.g. Redis restored from an old snapshot).
      if (isUniqueViolation(e)) return "seq_conflict";
      throw e;
    }
  }

  async messagesSince(roomId: string, cursor: SyncCursor, limit: number = LIMITS.syncMessagesPerRoom): Promise<MsgFrame[]> {
    const [column, value] = "sinceSeq" in cursor ? ["seq", cursor.sinceSeq] : ["sent_at", cursor.since];
    const { rows } = await this.pool.query(
      `SELECT m.*, r.room_name FROM messages m JOIN rooms r ON r.room_id = m.room_id
       WHERE m.room_id = $1 AND m.${column} > $2 ORDER BY m.seq DESC LIMIT $3`,
      [roomId, value, limit]
    );
    return rows.reverse().map(toFrame);
  }

  /**
   * Seq cursors in one round trip: the membership check, the "anything new?" check against rooms.last_seq, and the
   * newest [limit] + 1 messages of each room (the extra row only tells that there were more). Time cursors (protocol
   * v1) keep the per-room query.
   */
  async syncRooms(userId: string, cursors: RoomCursor[], limit: number): Promise<RoomSync[]> {
    const bySeq = cursors.filter((c): c is { roomId: string; sinceSeq: number } => "sinceSeq" in c);
    const result: RoomSync[] = [];
    if (bySeq.length > 0) {
      const { rows } = await this.pool.query(
        `SELECT c.room_id AS cursor_room, r.room_name, r.last_seq, m.*
         FROM unnest($1::text[], $2::bigint[]) AS c(room_id, since)
         JOIN room_members rm ON rm.room_id = c.room_id AND rm.user_id = $3
         JOIN rooms r ON r.room_id = c.room_id
         LEFT JOIN LATERAL (
           SELECT * FROM messages m
           WHERE m.room_id = c.room_id AND m.seq > c.since AND r.last_seq > c.since
           ORDER BY m.seq DESC LIMIT $4
         ) m ON true`,
        [bySeq.map((c) => c.roomId), bySeq.map((c) => c.sinceSeq), userId, limit + 1]
      );
      const rooms = new Map<string, RoomSync>();
      for (const row of rows) {
        const roomId = row.cursor_room as string;
        let room = rooms.get(roomId);
        if (!room) {
          room = { roomId, lastSeq: Number(row.last_seq), messages: [], truncated: false };
          rooms.set(roomId, room);
        }
        if (row.seq !== null) room.messages.push(toFrame({ ...row, room_id: roomId }));
      }
      for (const room of rooms.values()) result.push(trimSync(room, limit));
    }
    for (const c of cursors) {
      if ("sinceSeq" in c || !(await this.isMember(userId, c.roomId))) continue;
      const messages = await this.messagesSince(c.roomId, c, limit + 1);
      result.push(trimSync({ roomId: c.roomId, lastSeq: await this.lastSeq(c.roomId), messages, truncated: false }, limit));
    }
    return result;
  }

  async messagesBefore(roomId: string, beforeSeq: number, limit: number): Promise<MsgFrame[]> {
    const { rows } = await this.pool.query(
      `SELECT m.*, r.room_name FROM messages m JOIN rooms r ON r.room_id = m.room_id
       WHERE m.room_id = $1 AND m.seq < $2 ORDER BY m.seq DESC LIMIT $3`,
      [roomId, beforeSeq, limit]
    );
    return rows.reverse().map(toFrame);
  }

  async deletedAmong(userIds: string[]): Promise<Set<string>> {
    if (userIds.length === 0) return new Set();
    const { rows } = await this.pool.query("SELECT user_id FROM deleted_users WHERE user_id = ANY($1::uuid[])", [userIds]);
    return new Set(rows.map((r) => r.user_id as string));
  }

  async missedSince(userIds: string[], sinceMs: number, limit: number): Promise<MissedRoom[]> {
    if (userIds.length === 0) return [];
    // The recent messages of the users' rooms (messages_room_sent per room), numbered per room to keep [limit].
    const { rows } = await this.pool.query(
      `SELECT rm.user_id, m.room_id, m.seq FROM (
         SELECT room_id, seq, ROW_NUMBER() OVER (PARTITION BY room_id ORDER BY seq) AS n
         FROM messages
         WHERE sent_at >= $2 AND room_id IN (SELECT room_id FROM room_members WHERE user_id = ANY($1::uuid[]))
       ) m JOIN room_members rm ON rm.room_id = m.room_id AND rm.user_id = ANY($1::uuid[])
       WHERE m.n <= $3 ORDER BY m.room_id, m.seq`,
      [userIds, sinceMs, limit]
    );
    const result = new Map<string, MissedRoom>();
    for (const r of rows) {
      const key = `${r.user_id}\u0000${r.room_id}`;
      if (!result.has(key)) result.set(key, { userId: r.user_id, roomId: r.room_id, seqs: [] });
      result.get(key)!.seqs.push(Number(r.seq));
    }
    return [...result.values()];
  }

  async deletedSendersIn(roomIds: string[]): Promise<Map<string, string[]>> {
    const result = new Map<string, string[]>();
    if (roomIds.length === 0) return result;
    const { rows } = await this.pool.query(
      "SELECT room_id, user_id FROM room_deleted_senders WHERE room_id = ANY($1::text[])",
      [roomIds]
    );
    for (const r of rows) result.set(r.room_id, [...(result.get(r.room_id) ?? []), r.user_id]);
    return result;
  }
}

class PgUserStore implements UserStore {
  constructor(private readonly pool: PgPool) {}

  async createUser(user: User): Promise<CreateUserResult> {
    return withTransaction(this.pool, async (tx) => {
      const claimed = await tx.query(
        "INSERT INTO user_emails (email_lower, user_id) VALUES ($1, $2) ON CONFLICT DO NOTHING",
        [user.email.toLowerCase(), user.id]
      );
      if ((claimed.rowCount ?? 0) === 0) return "email_taken" as const;
      await tx.query(
        `INSERT INTO users (id, email, display_name, password_hash, token_version, created_at)
         VALUES ($1, $2, $3, $4, $5, $6)`,
        [user.id, user.email, user.displayName, user.passwordHash, user.tokenVersion, user.createdAt]
      );
      return "created" as const;
    });
  }

  async findByEmail(emailLower: string): Promise<User | undefined> {
    // Two point lookups rather than a join, so the users lookup is pruned to one partition by its id.
    const { rows } = await this.pool.query("SELECT user_id FROM user_emails WHERE email_lower = $1", [emailLower]);
    return rows[0] ? this.findById(rows[0].user_id) : undefined;
  }

  async findById(id: string): Promise<User | undefined> {
    const { rows } = await this.pool.query("SELECT * FROM users WHERE id = $1", [id]);
    return rows[0] ? toUser(rows[0]) : undefined;
  }

  async updateDisplayName(id: string, displayName: string): Promise<User | undefined> {
    const { rows } = await this.pool.query("UPDATE users SET display_name = $2 WHERE id = $1 RETURNING *", [
      id,
      displayName,
    ]);
    return rows[0] ? toUser(rows[0]) : undefined;
  }

  async bumpTokenVersion(id: string): Promise<number> {
    const { rows } = await this.pool.query(
      "UPDATE users SET token_version = token_version + 1 WHERE id = $1 RETURNING token_version",
      [id]
    );
    return Number(rows[0]?.token_version ?? 0);
  }

  async updatePassword(id: string, passwordHash: string): Promise<void> {
    await this.pool.query("UPDATE users SET password_hash = $2 WHERE id = $1", [id, passwordHash]);
  }

  async deleteUser(id: string, now: number): Promise<string[]> {
    return withTransaction(this.pool, async (tx) => {
      // room_members_user index; devices is partitioned by user_id; user_emails by its key, read from the user row.
      const { rows } = await tx.query("DELETE FROM room_members WHERE user_id = $1 RETURNING room_id", [id]);
      const rooms = rows.map((r) => r.room_id as string);
      await tx.query("INSERT INTO deleted_users (user_id, deleted_at) VALUES ($1, $2) ON CONFLICT DO NOTHING", [id, now]);
      if (rooms.length > 0) {
        await tx.query(
          "INSERT INTO room_deleted_senders (room_id, user_id) SELECT unnest($1::text[]), $2::uuid ON CONFLICT DO NOTHING",
          [rooms, id]
        );
      }
      await tx.query("DELETE FROM devices WHERE user_id = $1", [id]);
      await tx.query(
        "DELETE FROM user_emails WHERE email_lower = (SELECT lower(email) FROM users WHERE id = $1) AND user_id = $1",
        [id]
      );
      await tx.query("DELETE FROM users WHERE id = $1", [id]);
      return rooms;
    });
  }
}

class PgDeviceStore implements DeviceStore {
  constructor(private readonly pool: PgPool) {}

  async upsertDevice(device: Device, appVersion: string | undefined, now: number): Promise<void> {
    await withTransaction(this.pool, async (tx) => {
      // A token belongs to one install: drop it from any other account that used this phone before.
      await tx.query("DELETE FROM devices WHERE push_token = $1 AND NOT (user_id = $2 AND device_id = $3)", [
        device.token,
        device.userId,
        device.deviceId,
      ]);
      await tx.query(
        `INSERT INTO devices (user_id, device_id, provider, push_token, app_version, updated_at)
         VALUES ($1, $2, $3, $4, $5, $6)
         ON CONFLICT (user_id, device_id) DO UPDATE SET provider = excluded.provider,
           push_token = excluded.push_token, app_version = excluded.app_version, updated_at = excluded.updated_at`,
        [device.userId, device.deviceId, device.provider, device.token, appVersion ?? null, now]
      );
    });
  }

  async forUsers(userIds: string[]): Promise<Device[]> {
    if (userIds.length === 0) return [];
    const { rows } = await this.pool.query(
      "SELECT user_id, device_id, provider, push_token FROM devices WHERE user_id = ANY($1::uuid[])",
      [userIds]
    );
    return rows.map((r) => ({ userId: r.user_id, deviceId: r.device_id, provider: r.provider, token: r.push_token }));
  }

  async removeDevice(userId: string, deviceId: string): Promise<void> {
    await this.pool.query("DELETE FROM devices WHERE user_id = $1 AND device_id = $2", [userId, deviceId]);
  }

  async removeAllForUser(userId: string): Promise<void> {
    await this.pool.query("DELETE FROM devices WHERE user_id = $1", [userId]);
  }

  async removeToken(userId: string, token: string): Promise<void> {
    await this.pool.query("DELETE FROM devices WHERE user_id = $1 AND push_token = $2", [userId, token]);
  }
}

function toFrame(row: any): MsgFrame {
  return {
    type: "msg",
    id: row.client_msg_id,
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
