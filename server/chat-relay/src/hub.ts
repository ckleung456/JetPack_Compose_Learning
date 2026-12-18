import { LIMITS, cleanRoomName, parseClientFrame, toRoomId, type ClientFrame, type MsgFrame, type PushProviderName, type ServerFrame } from "./protocol.js";
import type { PushSender } from "./push.js";
import type { Store } from "./store.js";

/** One app connection, independent of the WebSocket library so the hub can be tested directly. */
export interface Connection {
  send(frame: ServerFrame): void;
  close(code: number, reason: string): void;
  userId?: string;
}

const RATE_WINDOW_MS = 10_000;
const RATE_MAX_FRAMES = 100;

/**
 * The chat logic. A user's devices are "online" while connected; messages for online members go over the socket,
 * and members without a connection (app in the background or closed) get a push instead.
 */
export class Hub {
  private online = new Map<string, Set<Connection>>();
  private rate = new WeakMap<Connection, { windowStart: number; count: number }>();
  private lastSentAt = 0;

  constructor(
    private readonly store: Store,
    private readonly push: PushSender,
    private readonly now: () => number = Date.now
  ) {}

  disconnected(conn: Connection): void {
    if (!conn.userId) return;
    const conns = this.online.get(conn.userId);
    conns?.delete(conn);
    if (conns?.size === 0) this.online.delete(conn.userId);
  }

  isOnline(userId: string): boolean {
    return (this.online.get(userId)?.size ?? 0) > 0;
  }

  async receive(conn: Connection, text: string): Promise<void> {
    if (!this.withinRate(conn)) {
      conn.close(1008, "rate limit");
      return;
    }
    const frame = parseClientFrame(text);
    if (!frame) {
      conn.send({ type: "error", code: "bad_frame" });
      return;
    }
    if (frame.type !== "hello" && !conn.userId) {
      conn.send({ type: "error", code: "hello_first", ...("reqId" in frame ? { reqId: frame.reqId } : {}) });
      return;
    }
    await this.handle(conn, frame);
  }

  private async handle(conn: Connection, frame: ClientFrame): Promise<void> {
    const userId = conn.userId!;
    switch (frame.type) {
      case "hello": {
        if (conn.userId && conn.userId !== frame.userId) this.disconnected(conn);
        conn.userId = frame.userId;
        if (!this.online.has(frame.userId)) this.online.set(frame.userId, new Set());
        this.online.get(frame.userId)!.add(conn);
        this.store.setMemberships(frame.userId, frame.rooms, this.now());
        return;
      }
      case "join":
        this.store.ensureRoom({ roomId: frame.roomId, roomName: cleanRoomName(frame.roomName) }, this.now());
        this.store.addMember(userId, frame.roomId);
        return;
      case "leave":
        this.store.removeMember(userId, frame.roomId);
        return;
      case "search": {
        const q = toRoomId(frame.q);
        conn.send({ type: "search_result", reqId: frame.reqId, rooms: q ? this.store.searchRooms(q) : [] });
        return;
      }
      case "create": {
        const room = { roomId: frame.roomId, roomName: cleanRoomName(frame.roomName) };
        const created = this.store.ensureRoom(room, this.now());
        if (created) this.store.addMember(userId, room.roomId);
        conn.send({ type: "create_result", reqId: frame.reqId, created, room: this.store.getRoom(room.roomId)! });
        return;
      }
      case "sync":
        for (const cursor of frame.rooms) {
          if (!this.store.isMember(userId, cursor.roomId)) continue;
          for (const m of this.store.messagesSince(cursor.roomId, cursor.since)) conn.send(m);
        }
        return;
      case "register_push":
        this.store.upsertDevice({ userId, provider: frame.provider as PushProviderName, token: frame.token }, this.now());
        return;
      case "send":
        await this.onSend(conn, userId, frame);
        return;
    }
  }

  private async onSend(conn: Connection, userId: string, frame: Extract<ClientFrame, { type: "send" }>) {
    // A resend of a message we already stored (its ack was lost): ack again, don't duplicate.
    const existing = this.store.getMessage(frame.id);
    if (existing) {
      if (existing.senderId === userId) conn.send({ type: "ack", id: existing.id, sentAt: existing.sentAt });
      return;
    }
    const room = { roomId: frame.roomId, roomName: cleanRoomName(frame.roomName) };
    this.store.ensureRoom(room, this.now());
    // Sending to a room implies being in it (e.g. joined while offline before the hello arrived).
    this.store.addMember(userId, room.roomId);

    const message: MsgFrame = {
      type: "msg",
      id: frame.id,
      roomId: room.roomId,
      roomName: this.store.getRoom(room.roomId)!.roomName,
      senderId: userId,
      senderName: frame.senderName.slice(0, LIMITS.senderNameLength),
      text: frame.text,
      // Server time, strictly increasing, so clients can use it as a sync cursor.
      sentAt: (this.lastSentAt = Math.max(this.now(), this.lastSentAt + 1)),
    };
    this.store.insertMessage(message);
    conn.send({ type: "ack", id: message.id, sentAt: message.sentAt });

    const offline: string[] = [];
    for (const member of this.store.members(room.roomId)) {
      if (member === userId) continue;
      const conns = this.online.get(member);
      if (conns && conns.size > 0) conns.forEach((c) => c.send(message));
      else offline.push(member);
    }
    if (offline.length > 0) {
      const devices = this.store.devices(offline);
      const invalid = await this.push.send(devices, message);
      for (const token of invalid) {
        const device = devices.find((d) => d.token === token);
        if (device) this.store.removeDevice(device.userId, token);
      }
    }
  }

  private withinRate(conn: Connection): boolean {
    const now = this.now();
    const r = this.rate.get(conn);
    if (!r || now - r.windowStart > RATE_WINDOW_MS) {
      this.rate.set(conn, { windowStart: now, count: 1 });
      return true;
    }
    r.count++;
    return r.count <= RATE_MAX_FRAMES;
  }
}
