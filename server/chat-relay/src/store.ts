import { DatabaseSync } from "node:sqlite";
import { LIMITS, type MsgFrame, type PushProviderName, type RoomDto } from "./protocol.js";

export interface Device {
  userId: string;
  provider: PushProviderName;
  token: string;
}

/** Rooms, messages, who is in which room, and where to push. SQLite via Node's built-in node:sqlite. */
export class Store {
  private db: DatabaseSync;

  constructor(path = ":memory:", private readonly historyPerRoom = 500) {
    this.db = new DatabaseSync(path);
    this.db.exec(`
      PRAGMA journal_mode = WAL;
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
      CREATE TABLE IF NOT EXISTS devices (
        user_id TEXT PRIMARY KEY, provider TEXT NOT NULL, token TEXT NOT NULL, updated_at INTEGER NOT NULL
      );
    `);
  }

  getRoom(roomId: string): RoomDto | undefined {
    const row = this.db.prepare("SELECT room_id, room_name FROM rooms WHERE room_id = ?").get(roomId) as any;
    return row ? { roomId: row.room_id, roomName: row.room_name } : undefined;
  }

  /** Creates the room if missing. Returns whether it was created. */
  ensureRoom(room: RoomDto, now: number): boolean {
    const r = this.db
      .prepare("INSERT OR IGNORE INTO rooms (room_id, room_name, created_at) VALUES (?, ?, ?)")
      .run(room.roomId, room.roomName, now);
    return Number(r.changes) > 0;
  }

  searchRooms(query: string): RoomDto[] {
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

  addMember(userId: string, roomId: string): void {
    this.db.prepare("INSERT OR IGNORE INTO members (user_id, room_id) VALUES (?, ?)").run(userId, roomId);
  }

  removeMember(userId: string, roomId: string): void {
    this.db.prepare("DELETE FROM members WHERE user_id = ? AND room_id = ?").run(userId, roomId);
  }

  /** Replaces the user's memberships with exactly [rooms] (the app's own list is the truth). */
  setMemberships(userId: string, rooms: RoomDto[], now: number): void {
    this.db.exec("BEGIN");
    try {
      this.db.prepare("DELETE FROM members WHERE user_id = ?").run(userId);
      for (const room of rooms) {
        this.ensureRoom(room, now);
        this.addMember(userId, room.roomId);
      }
      this.db.exec("COMMIT");
    } catch (e) {
      this.db.exec("ROLLBACK");
      throw e;
    }
  }

  isMember(userId: string, roomId: string): boolean {
    return !!this.db.prepare("SELECT 1 FROM members WHERE user_id = ? AND room_id = ?").get(userId, roomId);
  }

  members(roomId: string): string[] {
    return (this.db.prepare("SELECT user_id FROM members WHERE room_id = ?").all(roomId) as any[]).map((r) => r.user_id);
  }

  getMessage(id: string): MsgFrame | undefined {
    const row = this.db.prepare("SELECT * FROM messages WHERE id = ?").get(id) as any;
    return row ? this.toFrame(row) : undefined;
  }

  insertMessage(m: MsgFrame): void {
    this.db
      .prepare("INSERT INTO messages (id, room_id, sender_id, sender_name, text, sent_at) VALUES (?, ?, ?, ?, ?, ?)")
      .run(m.id, m.roomId, m.senderId, m.senderName, m.text, m.sentAt);
    // Keep only the newest [historyPerRoom] messages per room.
    this.db
      .prepare(
        `DELETE FROM messages WHERE room_id = ? AND id NOT IN (
           SELECT id FROM messages WHERE room_id = ? ORDER BY sent_at DESC LIMIT ?)`
      )
      .run(m.roomId, m.roomId, this.historyPerRoom);
  }

  /** Messages after [since], oldest first, at most [limit] (the newest ones if there are more). */
  messagesSince(roomId: string, since: number, limit = LIMITS.syncMessagesPerRoom): MsgFrame[] {
    const rows = this.db
      .prepare(
        `SELECT m.*, r.room_name FROM messages m JOIN rooms r ON r.room_id = m.room_id
         WHERE m.room_id = ? AND m.sent_at > ? ORDER BY m.sent_at DESC LIMIT ?`
      )
      .all(roomId, since, limit) as any[];
    return rows.reverse().map((r) => this.toFrame(r));
  }

  upsertDevice(device: Device, now: number): void {
    this.db
      .prepare(
        `INSERT INTO devices (user_id, provider, token, updated_at) VALUES (?, ?, ?, ?)
         ON CONFLICT (user_id) DO UPDATE SET provider = excluded.provider, token = excluded.token,
           updated_at = excluded.updated_at`
      )
      .run(device.userId, device.provider, device.token, now);
  }

  devices(userIds: string[]): Device[] {
    if (userIds.length === 0) return [];
    const marks = userIds.map(() => "?").join(",");
    return (this.db.prepare(`SELECT user_id, provider, token FROM devices WHERE user_id IN (${marks})`).all(...userIds) as any[]).map(
      (r) => ({ userId: r.user_id, provider: r.provider, token: r.token })
    );
  }

  removeDevice(userId: string, token: string): void {
    this.db.prepare("DELETE FROM devices WHERE user_id = ? AND token = ?").run(userId, token);
  }

  close(): void {
    this.db.close();
  }

  private toFrame(row: any): MsgFrame {
    const roomName = row.room_name ?? this.getRoom(row.room_id)?.roomName ?? row.room_id;
    return {
      type: "msg",
      id: row.id,
      roomId: row.room_id,
      roomName,
      senderId: row.sender_id,
      senderName: row.sender_name,
      text: row.text,
      sentAt: Number(row.sent_at),
    };
  }
}
