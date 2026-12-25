import { LIMITS, cleanRoomName, parseClientFrame, toRoomId, type ClientFrame, type MsgFrame, type PushProviderName, type ServerFrame } from "./protocol.js";
import type { PushSender } from "./push.js";
import { LIMITS_RATE, type RateLimiter } from "./ratelimit/index.js";
import type { SeqService } from "./seq/index.js";
import type { ChatStore, DeviceStore } from "./store/types.js";

/** One app connection, independent of the WebSocket library so the hub can be tested directly. */
export interface Connection {
  send(frame: ServerFrame): void;
  close(code: number, reason: string): void;
  userId?: string;
  /** Set when the socket was opened with a valid access token (see attach). */
  auth?: { sid: string; displayName: string };
}

export interface HubOptions {
  store: ChatStore;
  devices: DeviceStore;
  push: PushSender;
  seq: SeqService;
  limiter: RateLimiter;
  /** When true, connections must be attached with an account; hello's userId is never trusted. */
  authRequired?: boolean;
  now?: () => number;
}

/** WebSocket close code the app treats as "access token expired or revoked: refresh, then reconnect". */
export const CLOSE_UNAUTHORIZED = 4401;

const FLOOD_WINDOW_MS = 10_000;
const FLOOD_MAX_FRAMES = 100;
/** Attempts to store a message when its seq turns out to be taken (the counter was behind the database). */
const SEQ_ATTEMPTS = 3;

/**
 * The chat logic. A user's devices are "online" while connected; messages for online members go over the socket,
 * and members without a connection (app in the background or closed) get a push instead.
 */
export class Hub {
  private online = new Map<string, Set<Connection>>();
  private flood = new WeakMap<Connection, { windowStart: number; count: number }>();
  private lastSentAt = 0;
  private readonly store: ChatStore;
  private readonly devices: DeviceStore;
  private readonly push: PushSender;
  private readonly seq: SeqService;
  private readonly limiter: RateLimiter;
  private readonly authRequired: boolean;
  private readonly now: () => number;

  constructor(options: HubOptions) {
    this.store = options.store;
    this.devices = options.devices;
    this.push = options.push;
    this.seq = options.seq;
    this.limiter = options.limiter;
    this.authRequired = options.authRequired ?? true;
    this.now = options.now ?? Date.now;
  }

  /** A socket opened with a verified access token: it speaks for [userId] from the start. */
  attach(conn: Connection, userId: string, sid: string, displayName: string): void {
    conn.userId = userId;
    conn.auth = { sid, displayName };
    this.goOnline(conn, userId);
  }

  disconnected(conn: Connection): void {
    if (!conn.userId) return;
    const conns = this.online.get(conn.userId);
    conns?.delete(conn);
    if (conns?.size === 0) this.online.delete(conn.userId);
  }

  isOnline(userId: string): boolean {
    return (this.online.get(userId)?.size ?? 0) > 0;
  }

  /** The account's display name changed: later messages from its open sockets use the new one. */
  renameUser(userId: string, displayName: string): void {
    this.online.get(userId)?.forEach((c) => c.auth && (c.auth.displayName = displayName));
  }

  /** Closes the user's sockets (all, or only those of session [sid]) after a sign out. */
  closeUser(userId: string, sid?: string): void {
    for (const conn of [...(this.online.get(userId) ?? [])]) {
      if (sid === undefined || conn.auth?.sid === sid) conn.close(CLOSE_UNAUTHORIZED, "signed out");
    }
  }

  async receive(conn: Connection, text: string): Promise<void> {
    if (!this.withinFloodLimit(conn)) {
      conn.close(1008, "rate limit");
      return;
    }
    const frame = parseClientFrame(text);
    if (!frame) {
      conn.send({ type: "error", code: "bad_frame" });
      return;
    }
    if (this.authRequired && !conn.auth) {
      conn.close(CLOSE_UNAUTHORIZED, "unauthorized");
      return;
    }
    if (frame.type !== "hello" && !conn.userId) {
      conn.send({ type: "error", code: "hello_first", ...("reqId" in frame ? { reqId: frame.reqId } : {}) });
      return;
    }
    await this.handle(conn, frame);
  }

  private goOnline(conn: Connection, userId: string) {
    if (!this.online.has(userId)) this.online.set(userId, new Set());
    this.online.get(userId)!.add(conn);
  }

  private async handle(conn: Connection, frame: ClientFrame): Promise<void> {
    const now = this.now();
    switch (frame.type) {
      case "hello": {
        if (!conn.auth) {
          // Anonymous mode (AUTH_REQUIRED=false): the app's own id, as in protocol v1.
          if (!frame.userId) {
            conn.send({ type: "error", code: "bad_frame", message: "userId required" });
            return;
          }
          if (conn.userId && conn.userId !== frame.userId) this.disconnected(conn);
          conn.userId = frame.userId;
          this.goOnline(conn, frame.userId);
        }
        await this.store.setMemberships(conn.userId!, frame.rooms, now);
        return;
      }
      case "join":
        await this.store.ensureRoom({ roomId: frame.roomId, roomName: cleanRoomName(frame.roomName) }, now, conn.userId);
        await this.store.addMember(conn.userId!, frame.roomId, now);
        return;
      case "leave":
        await this.store.removeMember(conn.userId!, frame.roomId);
        return;
      case "search": {
        const q = toRoomId(frame.q);
        conn.send({ type: "search_result", reqId: frame.reqId, rooms: q ? await this.store.searchRooms(q) : [] });
        return;
      }
      case "create": {
        const room = { roomId: frame.roomId, roomName: cleanRoomName(frame.roomName) };
        // A retry of our own create whose reply was lost counts as created, so the app doesn't offer to "join" the
        // room this user just made. Creating someone else's room name still answers created: false.
        const created =
          (await this.store.ensureRoom(room, now, conn.userId)) ||
          (await this.store.roomCreatedBy(room.roomId)) === conn.userId;
        if (created) await this.store.addMember(conn.userId!, room.roomId, now);
        conn.send({ type: "create_result", reqId: frame.reqId, created, room: (await this.store.getRoom(room.roomId))! });
        return;
      }
      case "sync":
        for (const cursor of frame.rooms) {
          if (!(await this.store.isMember(conn.userId!, cursor.roomId))) continue;
          // Clients may send both fields, one of them null; a numeric sinceSeq wins.
          const c = cursor as { sinceSeq?: unknown; since?: unknown };
          const since = typeof c.sinceSeq === "number" ? { sinceSeq: c.sinceSeq } : { since: Number(c.since) };
          for (const m of await this.store.messagesSince(cursor.roomId, since)) conn.send(m);
        }
        return;
      case "register_push":
        // Protocol v1 path; v2 apps register through PUT /v1/devices/{deviceId} instead.
        await this.devices.upsertDevice(
          { userId: conn.userId!, deviceId: "legacy", provider: frame.provider as PushProviderName, token: frame.token },
          undefined,
          now
        );
        return;
      case "send":
        await this.onSend(conn, conn.userId!, frame);
        return;
    }
  }

  private async onSend(conn: Connection, userId: string, frame: Extract<ClientFrame, { type: "send" }>) {
    const room = { roomId: frame.roomId, roomName: cleanRoomName(frame.roomName) };
    // A resend of a message we already stored (its ack was lost): ack again, don't duplicate, don't rate-limit.
    const existing = await this.store.getMessage(room.roomId, frame.id);
    if (existing) {
      if (existing.senderId === userId) this.ack(conn, existing);
      return;
    }
    for (const [key, limit] of [
      [`send:user:${userId}`, LIMITS_RATE.sendsPerUser],
      [`send:room:${room.roomId}`, LIMITS_RATE.sendsPerRoom],
    ] as const) {
      const decision = await this.limiter.hit(key, limit, LIMITS_RATE.sendWindowMs);
      if (!decision.allowed) {
        // The socket stays open; the app marks the message failed and lets the user resend.
        conn.send({ type: "error", code: "rate_limited", id: frame.id, retryAfterMs: decision.retryAfterMs });
        return;
      }
    }

    const now = this.now();
    await this.store.ensureRoom(room, now, userId);
    // Sending to a room implies being in it (e.g. joined while offline before the hello arrived).
    await this.store.addMember(userId, room.roomId, now);

    const message = await this.storeWithSeq(conn, userId, room.roomId, frame);
    if (!message) return;
    this.ack(conn, message);
    await this.fanOut(userId, message);
  }

  /** Numbers and stores the message. Returns null if it was handled otherwise (a concurrent duplicate, an error). */
  private async storeWithSeq(
    conn: Connection,
    userId: string,
    roomId: string,
    frame: Extract<ClientFrame, { type: "send" }>
  ): Promise<MsgFrame | null> {
    const roomName = (await this.store.getRoom(roomId))!.roomName;
    for (let attempt = 0; attempt < SEQ_ATTEMPTS; attempt++) {
      const message: MsgFrame = {
        type: "msg",
        id: frame.id,
        roomId,
        roomName,
        senderId: userId,
        // An account's name, or (anonymous mode) what the app says.
        senderName: (conn.auth?.displayName ?? frame.senderName).slice(0, LIMITS.senderNameLength),
        text: frame.text,
        // Server time, strictly increasing, for display and v1 sync cursors.
        sentAt: (this.lastSentAt = Math.max(this.now(), this.lastSentAt + 1)),
        seq: await this.seq.next(roomId),
      };
      const result = await this.store.insertMessage(message);
      if (result === "ok") return message;
      if (result === "duplicate_id") {
        // The same message arrived twice at once (two sockets, or a retry racing the first try). The seq taken for
        // this attempt is left unused: a gap in the room's numbering, which is harmless (sync asks for seq > cursor).
        const stored = await this.store.getMessage(roomId, frame.id);
        if (stored && stored.senderId === userId) this.ack(conn, stored);
        return null;
      }
      // seq_conflict: the counter is behind the database. Move it past the stored maximum and try again.
      await this.seq.reseed(roomId, await this.store.lastSeq(roomId));
    }
    conn.send({ type: "error", code: "internal", id: frame.id, message: "could not order the message" });
    return null;
  }

  private ack(conn: Connection, m: MsgFrame) {
    conn.send({ type: "ack", id: m.id, sentAt: m.sentAt, seq: m.seq });
  }

  private async fanOut(senderId: string, message: MsgFrame) {
    const offline: string[] = [];
    for (const member of await this.store.members(message.roomId)) {
      if (member === senderId) continue;
      const conns = this.online.get(member);
      if (conns && conns.size > 0) conns.forEach((c) => c.send(message));
      else offline.push(member);
    }
    if (offline.length === 0) return;
    // Every install of every offline member (a user may have a phone and a tablet).
    const devices = await this.devices.forUsers(offline);
    const invalid = new Set(await this.push.send(devices, message));
    for (const device of devices) {
      if (invalid.has(device.token)) await this.devices.removeToken(device.userId, device.token);
    }
  }

  /** Guards against a misbehaving client: too many frames of any kind closes the socket. */
  private withinFloodLimit(conn: Connection): boolean {
    const now = this.now();
    const r = this.flood.get(conn);
    if (!r || now - r.windowStart > FLOOD_WINDOW_MS) {
      this.flood.set(conn, { windowStart: now, count: 1 });
      return true;
    }
    r.count++;
    return r.count <= FLOOD_MAX_FRAMES;
  }
}
