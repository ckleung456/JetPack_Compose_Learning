import { MemoryPushQueue, type PushJob, type PushQueue } from "./delivery/pushQueue.js";
import { MemoryMembers, type MemberCache } from "./members/index.js";
import { LIMITS, PROTOCOL_VERSION, cleanName, cleanRoomName, parseClientFrame, toRoomId, type ClientFrame, type MsgFrame, type PushProviderName, type ServerFrame } from "./protocol.js";
import { SILENT_PUSH_PROVIDERS, type PushSender } from "./push.js";
import { LIMITS_RATE, type RateLimiter } from "./ratelimit/index.js";
import type { SeqService } from "./seq/index.js";
import type { ChatStore, DeviceStore, RoomCursor } from "./store/types.js";
import type { RoomDto } from "./protocol.js";

/** One app connection, independent of the WebSocket library so the hub can be tested directly. */
export interface Connection {
  send(frame: ServerFrame): void;
  close(code: number, reason: string): void;
  userId?: string;
  /** Set when the socket was opened with a valid access token (see attach). */
  auth?: { sid: string; displayName: string };
  /** The install this socket belongs to (hello.deviceId); unknown for apps before protocol v3. */
  deviceId?: string;
  /** Protocol version from the hello (1 when it doesn't say). */
  v?: number;
  /** The room the app has on screen (focus frame), which gets full messages even in a large room. */
  focusedRoom?: string | null;
}

export interface HubOptions {
  store: ChatStore;
  devices: DeviceStore;
  push: PushSender;
  seq: SeqService;
  limiter: RateLimiter;
  /** Room members by room; defaults to an in-process cache over [store]. */
  members?: MemberCache;
  /** Where push work goes; defaults to an in-process queue. */
  pushQueue?: (run: (job: PushJob) => Promise<void>) => PushQueue;
  /** When true, connections must be attached with an account; hello's userId is never trusted. */
  authRequired?: boolean;
  /**
   * Per user, the device ids with a live session (SessionStore.activeDeviceIds). When given, a push goes only to those
   * installs, and the registrations of signed-out devices are deleted as they are found. Left out in anonymous mode,
   * which has no sessions.
   */
  activeDevices?: (userIds: string[]) => Promise<Map<string, Set<string>>>;
  /** Rooms with more members than this get hints instead of messages, and coalesced notifications. */
  largeRoomMembers?: number;
  /** In a large room, offline members get at most one notification per this many ms. */
  pushCoalesceMs?: number;
  now?: () => number;
}

/**
 * A room couldn't be joined or created: [code] "rate_limited" when the user made too many rooms this hour (retry after
 * [retryAfterMs]), "too_many_rooms" when they are in LIMITS.membershipsPerUser rooms already.
 */
export class RoomLimitError extends Error {
  constructor(readonly code: "rate_limited" | "too_many_rooms", readonly retryAfterMs = 0) {
    super(code);
  }
}

const HOUR_MS = 60 * 60_000;

/** WebSocket close code the app treats as "access token expired or revoked: refresh, then reconnect". */
export const CLOSE_UNAUTHORIZED = 4401;

const FLOOD_WINDOW_MS = 10_000;
const FLOOD_MAX_FRAMES = 100;
/** Attempts to store a message when its seq turns out to be taken (the counter was behind the database). */
const SEQ_ATTEMPTS = 3;
/** First protocol version that understands sync_done, history, focus and room_hint. */
const V3 = 3;
const V4 = 4;

/**
 * The chat logic. A user's devices are "online" while connected. Each message goes over the socket to members'
 * connected devices (a full message, or in a large room a hint the app syncs on); members with no connection get a
 * notification push, and the unconnected devices of connected members a silent one.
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
  private readonly members: MemberCache;
  private readonly pushes: PushQueue;
  private readonly authRequired: boolean;
  private readonly activeDevices?: (userIds: string[]) => Promise<Map<string, Set<string>>>;
  private readonly largeRoomMembers: number;
  private readonly pushCoalesceMs: number;
  private readonly now: () => number;

  constructor(options: HubOptions) {
    this.store = options.store;
    this.devices = options.devices;
    this.push = options.push;
    this.seq = options.seq;
    this.limiter = options.limiter;
    this.now = options.now ?? Date.now;
    this.members = options.members ?? new MemoryMembers((roomId) => this.store.members(roomId), this.now);
    const run = (job: PushJob) => this.deliverPush(job);
    this.pushes = options.pushQueue ? options.pushQueue(run) : new MemoryPushQueue(run);
    this.authRequired = options.authRequired ?? true;
    this.activeDevices = options.activeDevices;
    this.largeRoomMembers = options.largeRoomMembers ?? 200;
    this.pushCoalesceMs = options.pushCoalesceMs ?? 60_000;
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

  /**
   * Closes the user's sockets except those of session [keepSid] (a password change: the other devices are signed out;
   * this one keeps its socket until its access token expires, then reconnects with the new tokens it was given).
   */
  closeUserExcept(userId: string, keepSid: string): void {
    for (const conn of [...(this.online.get(userId) ?? [])]) {
      if (conn.auth?.sid !== keepSid) conn.close(CLOSE_UNAUTHORIZED, "signed out");
    }
  }

  /**
   * Makes [userId] a member of the room, creating it if needed; returns the room as stored. Joining a room one is in
   * changes nothing. Used by the socket's `join` and by `PUT /v1/rooms/:roomId/membership`.
   */
  async joinRoom(userId: string, room: { roomId: string; roomName: string }): Promise<{ roomId: string; roomName: string }> {
    await this.admit(userId, room.roomId);
    const now = this.now();
    await this.store.ensureRoom({ roomId: room.roomId, roomName: cleanRoomName(room.roomName) }, now, userId);
    await this.store.addMember(userId, room.roomId, now);
    await this.members.added(userId, [room.roomId]);
    return (await this.store.getRoom(room.roomId))!;
  }

  /**
   * Throws [RoomLimitError] unless [userId] may be in [roomId]: they are in it already or below the membership cap,
   * and the room exists or they may create one more this hour. Joining an existing room never counts as creating.
   */
  private async admit(userId: string, roomId: string): Promise<void> {
    // A member: the room exists and nothing changes (the common case, one query on every send).
    if (await this.store.isMember(userId, roomId)) return;
    if ((await this.store.membershipCount(userId)) >= LIMITS.membershipsPerUser) throw new RoomLimitError("too_many_rooms");
    if (await this.store.getRoom(roomId)) return;
    const decision = await this.limiter.hit(`rooms:create:${userId}`, LIMITS_RATE.roomCreatesPerHour, HOUR_MS);
    if (!decision.allowed) throw new RoomLimitError("rate_limited", decision.retryAfterMs);
  }

  /**
   * The rooms of a hello this user may be in: every room that exists, and new ones while the hourly creation limit
   * allows. The rest are left out (the app's next join or send of them gets the limit error). A hello lists at most
   * LIMITS.roomsPerHello rooms and replaces the memberships, so it can't pass the membership cap.
   */
  private async admitHello(userId: string, rooms: RoomDto[]): Promise<RoomDto[]> {
    const existing = await this.store.existingRooms(rooms.map((r) => r.roomId));
    const admitted: RoomDto[] = [];
    let mayCreate = true;
    for (const room of rooms) {
      if (existing.has(room.roomId)) {
        admitted.push(room);
      } else if (mayCreate) {
        mayCreate = (await this.limiter.hit(`rooms:create:${userId}`, LIMITS_RATE.roomCreatesPerHour, HOUR_MS)).allowed;
        if (mayCreate) admitted.push(room);
      }
    }
    return admitted;
  }

  /**
   * Ends [userId]'s membership of the room; leaving a room one isn't in changes nothing. Used by the socket's
   * `leave` and by `DELETE /v1/rooms/:roomId/membership`.
   */
  async leaveRoom(userId: string, roomId: string): Promise<void> {
    await this.store.removeMember(userId, roomId);
    await this.members.removed(userId, [roomId]);
  }

  /** Marks [messages] whose sender's account was deleted (senderDeleted), so the app can label them. */
  private async labelDeletedSenders(messages: MsgFrame[]): Promise<void> {
    if (messages.length === 0) return;
    const deleted = await this.store.deletedAmong([...new Set(messages.map((m) => m.senderId))]);
    for (const m of messages) if (deleted.has(m.senderId)) m.senderDeleted = true;
  }

  /**
   * Account [userId] was deleted (its memberships already removed, [roomIds] being the rooms it was in): its sockets
   * close, and the members of those rooms who are connected now are told, so they label its messages "Deleted user"
   * at once. Members who are offline learn it from their next sync of the room (sync_done deletedSenders).
   */
  async userDeleted(userId: string, roomIds: string[]): Promise<void> {
    await this.members.removed(userId, roomIds);
    this.closeUser(userId);
    const told = new Set<Connection>();
    for (const roomId of roomIds) {
      for (const member of await this.members.members(roomId)) {
        for (const conn of this.online.get(member) ?? []) {
          if (told.has(conn)) continue;
          told.add(conn);
          conn.send({ type: "user_deleted", userId });
        }
      }
    }
  }

  /** Resolves once the pushes queued so far are sent (shutdown, tests). */
  flushPushes(): Promise<void> {
    return this.pushes.drain();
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
    try {
      await this.handle(conn, frame);
    } catch (e) {
      if (e instanceof RoomLimitError) {
        // An answer, not a failure: the app shows why the room couldn't be joined, created or sent to.
        const reqId = "reqId" in frame && typeof frame.reqId === "string" ? frame.reqId : undefined;
        const id = frame.type === "send" ? frame.id : undefined;
        conn.send({
          type: "error",
          code: e.code,
          ...(reqId ? { reqId } : {}),
          ...(id ? { id } : {}),
          ...(e.retryAfterMs ? { retryAfterMs: e.retryAfterMs } : {}),
        });
        return;
      }
      // Tell the app, so a request fails now instead of timing out and a message can be offered for resend.
      const reqId = "reqId" in frame && typeof frame.reqId === "string" ? frame.reqId : undefined;
      const id = frame.type === "send" ? frame.id : undefined;
      conn.send({ type: "error", code: "internal", ...(reqId ? { reqId } : {}), ...(id ? { id } : {}) });
      throw e;
    }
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
        conn.v = frame.v ?? 1;
        conn.deviceId = frame.deviceId ?? undefined;
        const rooms = await this.admitHello(conn.userId!, frame.rooms);
        const change = await this.store.setMemberships(conn.userId!, rooms, now);
        await this.members.added(conn.userId!, change.added);
        await this.members.removed(conn.userId!, change.removed);
        // Tells a v4 app it may wait for answers to join and leave. Older apps get nothing new.
        if (conn.v >= V4) conn.send({ type: "welcome", v: PROTOCOL_VERSION });
        return;
      }
      case "join": {
        const room = await this.joinRoom(conn.userId!, { roomId: frame.roomId, roomName: frame.roomName });
        // Joining again is harmless, so a retry whose first reply was lost gets the same answer.
        if (frame.reqId) conn.send({ type: "join_result", reqId: frame.reqId, room });
        return;
      }
      case "leave":
        await this.leaveRoom(conn.userId!, frame.roomId);
        if (frame.reqId) conn.send({ type: "leave_result", reqId: frame.reqId, roomId: frame.roomId });
        return;
      case "focus":
        conn.focusedRoom = frame.roomId;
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
        if (!(await this.store.getRoom(room.roomId))) await this.admit(conn.userId!, room.roomId);
        const created =
          (await this.store.ensureRoom(room, now, conn.userId)) ||
          (await this.store.roomCreatedBy(room.roomId)) === conn.userId;
        if (created) {
          await this.store.addMember(conn.userId!, room.roomId, now);
          await this.members.added(conn.userId!, [room.roomId]);
        }
        conn.send({ type: "create_result", reqId: frame.reqId, created, room: (await this.store.getRoom(room.roomId))! });
        return;
      }
      case "sync":
        await this.sync(conn, frame.rooms);
        return;
      case "history": {
        const limit = Math.min(frame.limit ?? LIMITS.historyMessages, LIMITS.historyMessages);
        const messages = (await this.store.isMember(conn.userId!, frame.roomId))
          ? await this.store.messagesBefore(frame.roomId, frame.beforeSeq, limit + 1)
          : [];
        await this.labelDeletedSenders(messages);
        conn.send({
          type: "history_result",
          reqId: frame.reqId,
          roomId: frame.roomId,
          messages: messages.slice(-limit),
          hasMore: messages.length > limit,
        });
        return;
      }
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

  private async sync(conn: Connection, rooms: Extract<ClientFrame, { type: "sync" }>["rooms"]) {
    const cursors: RoomCursor[] = rooms.map((cursor) => {
      // Clients may send both fields, one of them null; a numeric sinceSeq wins.
      const c = cursor as { sinceSeq?: unknown; since?: unknown };
      return typeof c.sinceSeq === "number"
        ? { roomId: cursor.roomId, sinceSeq: c.sinceSeq }
        : { roomId: cursor.roomId, since: Number(c.since) };
    });
    const synced = await this.store.syncRooms(conn.userId!, cursors, LIMITS.syncMessagesPerRoom);
    await this.labelDeletedSenders(synced.flatMap((room) => room.messages));
    const deletedSenders = await this.store.deletedSendersIn(synced.map((room) => room.roomId));
    for (const room of synced) {
      for (const m of room.messages) conn.send(m);
      if ((conn.v ?? 1) < V3) continue;
      const deleted = deletedSenders.get(room.roomId);
      conn.send({
        type: "sync_done",
        roomId: room.roomId,
        upToSeq: Math.max(room.lastSeq, room.messages.at(-1)?.seq ?? 0),
        truncated: room.truncated,
        ...(room.truncated ? { oldestSeq: room.messages[0].seq } : {}),
        ...(deleted ? { deletedSenders: deleted } : {}),
      });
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

    // Sending to a room implies joining it, and to a new room creating it: the same limits as a join.
    await this.admit(userId, room.roomId);
    const now = this.now();
    await this.store.ensureRoom(room, now, userId);
    // Sending to a room implies being in it (e.g. joined while offline before the hello arrived).
    await this.store.addMember(userId, room.roomId, now);

    const message = await this.storeWithSeq(conn, userId, room.roomId, frame);
    if (!message) return;
    this.ack(conn, message);
    await this.fanOut(conn, userId, message);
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
        senderName: (conn.auth?.displayName ?? (cleanName(frame.senderName) || "?")).slice(0, LIMITS.senderNameLength),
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

  /**
   * Socket frames go out now; push work is queued, so the sender's next frame doesn't wait for push services.
   *
   *   member state            small room                         large room
   *   connected somewhere     msg to each socket; silent push    msg to sockets showing the room, room_hint to
   *                           to its unconnected devices         the rest (v3); no push
   *   not connected           notification push                  notification push, at most one per window
   *
   * The sender's other sockets get the message too (they didn't send it); the sending socket has its ack.
   */
  private async fanOut(origin: Connection, senderId: string, message: MsgFrame) {
    const members = await this.members.members(message.roomId);
    // The send just made the sender a member if they weren't one yet.
    if (!members.includes(senderId)) await this.members.added(senderId, [message.roomId]);
    const large = members.length > this.largeRoomMembers;
    const hint: ServerFrame = { type: "room_hint", roomId: message.roomId, seq: message.seq };
    const offline: string[] = [];
    const elsewhere: PushJob["recipients"] = [];

    for (const member of new Set([...members, senderId])) {
      const conns = this.online.get(member);
      if (!conns || conns.size === 0) {
        if (member !== senderId) offline.push(member);
        continue;
      }
      for (const c of conns) {
        if (c === origin) continue;
        c.send(large && (c.v ?? 1) >= V3 && c.focusedRoom !== message.roomId ? hint : message);
      }
      if (member === senderId || large) continue;
      // Only when every socket says which install it is: otherwise we'd push to the device that has the message.
      const connected = [...conns].map((c) => c.deviceId);
      if (connected.every((d): d is string => d !== undefined)) elsewhere.push({ userId: member, skipDeviceIds: connected });
    }

    if (offline.length > 0 && (!large || (await this.coalesceAllows(message.roomId)))) {
      this.pushes.enqueue({ message, mode: "notify", recipients: offline.map((userId) => ({ userId })) });
    }
    if (elsewhere.length > 0) this.pushes.enqueue({ message, mode: "silent", recipients: elsewhere });
  }

  /** One notification fan-out per large room per window; the rest of the burst arrives with the next sync. */
  private async coalesceAllows(roomId: string): Promise<boolean> {
    return (await this.limiter.hit(`push:room:${roomId}`, 1, this.pushCoalesceMs)).allowed;
  }

  /** Runs one queued push job: every matching install of every recipient, then forgets tokens reported invalid. */
  private async deliverPush(job: PushJob): Promise<void> {
    const skip = new Map(job.recipients.map((r): [string, Set<string>] => [r.userId, new Set(r.skipDeviceIds)]));
    const silent = job.mode === "silent";
    // Every install of every recipient (a user may have a phone and a tablet), if it is still signed in.
    const devices = (await this.signedInDevices([...skip.keys()])).filter(
      (d) => !skip.get(d.userId)?.has(d.deviceId) && (!silent || SILENT_PUSH_PROVIDERS.has(d.provider))
    );
    if (devices.length === 0) return;
    const invalid = new Set(await this.push.send(devices, job.message, { silent }));
    await Promise.all(
      devices.filter((d) => invalid.has(d.token)).map((d) => this.devices.removeToken(d.userId, d.token))
    );
  }

  /**
   * The recipients' registered installs that still have a session. The others were signed out (everywhere, by
   * refresh-token reuse, or by their session expiring): their registrations are deleted, so the message text never
   * reaches a device nobody is signed in on.
   */
  private async signedInDevices(userIds: string[]) {
    const registered = await this.devices.forUsers(userIds);
    if (!this.activeDevices || registered.length === 0) return registered;
    const active = await this.activeDevices(userIds);
    const signedOut = registered.filter((d) => !active.get(d.userId)?.has(d.deviceId));
    await Promise.all(signedOut.map((d) => this.devices.removeDevice(d.userId, d.deviceId)));
    return registered.filter((d) => active.get(d.userId)?.has(d.deviceId));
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
