import { MemoryBroker, type ClusterBus, type ClusterEvent } from "./cluster/bus.js";
import { HEARTBEAT_MS, LocalPresence, type Presence, type RemoteSocket } from "./cluster/presence.js";
import { MemoryPushQueue, type PushJob, type PushQueue } from "./delivery/pushQueue.js";
import { LATENCY_BUCKETS, Metrics, type Counter, type Histogram } from "./infra/metrics.js";
import { MemoryMembers, type MemberCache } from "./members/index.js";
import { LIMITS, PROTOCOL_VERSION, cleanName, cleanRoomName, parseClientFrame, toRoomId, type ClientFrame, type MsgFrame, type PushProviderName, type ServerFrame } from "./protocol.js";
import { SILENT_PUSH_PROVIDERS, type PushSender } from "./push.js";
import { LIMITS_RATE, type RateLimiter } from "./ratelimit/index.js";
import type { SeqService } from "./seq/index.js";
import type { ChatStore, DeviceStore, MissedRoom, RoomCursor } from "./store/types.js";
import type { RoomDto } from "./protocol.js";

/** One app connection, independent of the WebSocket library so the hub can be tested directly. */
export interface Connection {
  send(frame: ServerFrame): void;
  /** Set by the hub when the connection is attached (unique within this instance). */
  id?: string;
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
  /**
   * The other server instances: the bus carries messages and control events to them, presence says where users'
   * sockets are. Both default to stand-ins for a single process.
   */
  bus?: ClusterBus;
  presence?: Presence;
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
  /** Resync pacing (see Hub.recover); defaults RESYNC_PER_SECOND and RESYNC_MAX_SPREAD_MS. */
  resyncPerSecond?: number;
  resyncMaxSpreadMs?: number;
  /** After a gap with no other instance in sight, how long to wait for their heartbeats before deciding it's alone. */
  gapRecheckMs?: number;
  now?: () => number;
  random?: () => number;
  /** Where the hub's metrics go (see README "Metrics"); its own registry when left out. */
  metrics?: Metrics;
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
const V5 = 5;
/** After a gap, hints sent per room to a v3/v4 app (one per message it may have missed). */
const RESYNC_HINTS_PER_ROOM = 50;
/** Close code asking an app (before v3) to reconnect, which syncs it. */
export const CLOSE_RESYNC = 1012;
/**
 * After a gap, sockets resynced per second per instance: up to this many go at once, more are spread at random over
 * count / RESYNC_PER_SECOND seconds (at most RESYNC_MAX_SPREAD_MS), so the apps' syncs don't reach the database in the
 * same second. A guess to tune with database metrics.
 */
export const RESYNC_PER_SECOND = 200;
export const RESYNC_MAX_SPREAD_MS = 30_000;

/**
 * The chat logic. A user's devices are "online" while connected. Each message goes over the socket to members'
 * connected devices (a full message, or in a large room a hint the app syncs on); members with no connection get a
 * notification push, and the unconnected devices of connected members a silent one.
 *
 * With several server instances, each holds its own sockets ([online]); [presence] says which other instances hold
 * which users' sockets, and [bus] carries each message to them once per instance. Control events (sign out, rename,
 * account deleted) go to every instance. See ClusterBus for what happens when an event is lost.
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
  private readonly bus: ClusterBus;
  private readonly presence: Presence;
  private readonly resyncPerSecond: number;
  private readonly resyncMaxSpreadMs: number;
  private readonly gapRecheckMs: number;
  private readonly random: () => number;
  /** Resyncs waiting for their turn (see recover), cancelled on stop. */
  private pendingResyncs = new Set<NodeJS.Timeout>();
  private readonly stats: {
    messages: Counter;
    lookupSeconds: Histogram;
    lookupUsers: Histogram;
    lookupFailures: Counter;
    resyncs: Counter;
    resyncsSkipped: Counter;
    resyncSockets: Counter;
  };
  private nextConnId = 0;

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
    this.bus = options.bus ?? new MemoryBroker().bus("local");
    this.presence = options.presence ?? new LocalPresence();
    this.resyncPerSecond = options.resyncPerSecond ?? RESYNC_PER_SECOND;
    this.resyncMaxSpreadMs = options.resyncMaxSpreadMs ?? RESYNC_MAX_SPREAD_MS;
    this.gapRecheckMs = options.gapRecheckMs ?? HEARTBEAT_MS + 1_000;
    this.random = options.random ?? Math.random;
    const metrics = options.metrics ?? new Metrics();
    this.stats = {
      messages: metrics.counter("relay_messages_total", "Messages stored and fanned out by this instance."),
      lookupSeconds: metrics.histogram("relay_presence_lookup_seconds", "Time to read where a message's recipients are connected (one per message).", LATENCY_BUCKETS),
      lookupUsers: metrics.histogram("relay_presence_lookup_users", "Users looked up per message: the room's members (the cost grows with this).", [1, 5, 10, 50, 100, 200, 500, 1_000, 5_000, 20_000]),
      lookupFailures: metrics.counter("relay_presence_lookup_failures_total", "Presence reads that failed (delivered on this instance only; a resync follows)."),
      resyncs: metrics.counter("relay_resyncs_total", "Resyncs run, by trigger: gap (own subscription) or broadcast (another instance's failed publish)."),
      resyncsSkipped: metrics.counter("relay_resyncs_skipped_total", "Gaps with no other instance in sight: nothing could be lost, nothing resynced."),
      resyncSockets: metrics.counter("relay_resync_sockets_total", "Sockets told to resync, by form: resync (v5), hints (v3/v4), close (older)."),
    };
    metrics.gaugeFn("relay_sockets", "Open sockets on this instance.", () => {
      let n = 0;
      for (const conns of this.online.values()) n += conns.size;
      return n;
    });
    metrics.gaugeFn("relay_users_connected", "Users with at least one socket on this instance.", () => this.online.size);
    this.bus.onEvent((event) => void this.onClusterEvent(event).catch((e) => console.error("cluster event failed", e)));
    this.bus.onGap((sinceMs) => void this.recoverAfterGap(sinceMs).catch((e) => console.error("resync failed", e)));
  }

  /** Joins the other instances (presence heartbeat, subscriptions) and starts the push workers. */
  async start(): Promise<void> {
    await this.presence.start();
    await this.bus.start();
    await this.pushes.start?.();
  }

  /** Leaves: pushes queued so far still go out; this instance's sockets stop counting as connected. */
  async stop(): Promise<void> {
    this.pendingResyncs.forEach(clearTimeout);
    this.pendingResyncs.clear();
    await this.pushes.drain();
    await this.pushes.stop?.();
    await this.bus.stop().catch((e) => console.warn("cluster bus stop failed", e));
    await this.presence.stop().catch((e) => console.warn("presence stop failed", e));
  }

  /** For /readyz: false while this instance may be missing events from the others. */
  get clusterHealthy(): boolean {
    return this.bus.healthy;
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
    if (conn.id) this.background(this.presence.disconnected(conn.id, conn.userId), "presence");
  }

  isOnline(userId: string): boolean {
    return (this.online.get(userId)?.size ?? 0) > 0;
  }

  /** The account's display name changed: later messages from its open sockets (on every instance) use the new one. */
  renameUser(userId: string, displayName: string): void {
    this.renameLocal(userId, displayName);
    this.background(this.bus.toAll({ kind: "rename", userId, displayName }), "rename");
  }

  /** Closes the user's sockets on every instance (all, or only those of session [sid]) after a sign out. */
  closeUser(userId: string, sid?: string): void {
    this.closeLocal(userId, sid);
    this.background(this.bus.toAll({ kind: "close_user", userId, ...(sid === undefined ? {} : { sid }) }), "close");
  }

  /**
   * Closes the user's sockets except those of session [keepSid] (a password change: the other devices are signed out;
   * this one keeps its socket until its access token expires, then reconnects with the new tokens it was given).
   */
  closeUserExcept(userId: string, keepSid: string): void {
    this.closeLocal(userId, undefined, keepSid);
    this.background(this.bus.toAll({ kind: "close_user", userId, exceptSid: keepSid }), "close");
  }

  private renameLocal(userId: string, displayName: string) {
    this.online.get(userId)?.forEach((c) => c.auth && (c.auth.displayName = displayName));
  }

  private closeLocal(userId: string, sid?: string, exceptSid?: string) {
    for (const conn of [...(this.online.get(userId) ?? [])]) {
      const matches = exceptSid !== undefined ? conn.auth?.sid !== exceptSid : sid === undefined || conn.auth?.sid === sid;
      if (matches) conn.close(CLOSE_UNAUTHORIZED, "signed out");
    }
  }

  /** Runs [work] without waiting for it; a failure is logged (the cluster events are best effort, see ClusterBus). */
  private background(work: Promise<unknown>, what: string) {
    work.catch((e) => console.warn(`${what} failed`, e));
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
    const recipients = new Set<string>();
    for (const roomId of roomIds) (await this.members.members(roomId)).forEach((m) => recipients.add(m));
    this.tellDeletedLocal(userId, [...recipients]);
    await this.bus.toAll({ kind: "user_deleted", userId, recipients: [...recipients] });
  }

  private tellDeletedLocal(userId: string, recipients: string[]) {
    for (const member of recipients) {
      for (const conn of this.online.get(member) ?? []) conn.send({ type: "user_deleted", userId });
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
    conn.id ??= `c${++this.nextConnId}`;
    this.announce(conn);
  }

  /** Tells the other instances that this socket is here (and, once its hello says, which install it is). */
  private announce(conn: Connection) {
    if (conn.id && conn.userId) this.background(this.presence.connected(conn.id, conn.userId, conn.deviceId ?? null), "presence");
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
        if (conn.deviceId) this.announce(conn);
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
   * The sender's other sockets get the message too (they didn't send it); the sending socket has its ack. Sockets on
   * other instances get it through the bus: one event per instance holding any of the members' sockets, and that
   * instance chooses message or hint per socket ([deliverLocal]). "Connected somewhere" counts every instance.
   */
  private async fanOut(origin: Connection, senderId: string, message: MsgFrame) {
    const members = await this.members.members(message.roomId);
    // The send just made the sender a member if they weren't one yet.
    if (!members.includes(senderId)) await this.members.added(senderId, [message.roomId]);
    const large = members.length > this.largeRoomMembers;
    const everyone = [...new Set([...members, senderId])];

    this.stats.messages.inc();
    this.deliverLocal(message, everyone, large, origin);
    const remote = await this.remoteSockets(everyone);
    const byInstance = new Map<string, string[]>();
    for (const [userId, sockets] of remote) {
      for (const instanceId of new Set(sockets.map((s) => s.instanceId))) {
        if (!byInstance.has(instanceId)) byInstance.set(instanceId, []);
        byInstance.get(instanceId)!.push(userId);
      }
    }
    await Promise.all(
      [...byInstance].map(([instanceId, recipients]) =>
        this.bus.toInstance(instanceId, { kind: "deliver", message, recipients, large })
      )
    );

    const offline: string[] = [];
    const elsewhere: PushJob["recipients"] = [];
    for (const member of everyone) {
      if (member === senderId) continue;
      const here = [...(this.online.get(member) ?? [])];
      const there = remote.get(member) ?? [];
      if (here.length === 0 && there.length === 0) {
        offline.push(member);
        continue;
      }
      if (large) continue;
      // Only when every socket says which install it is: otherwise we'd push to the device that has the message.
      const connected = [...here.map((c) => c.deviceId ?? null), ...there.map((s) => s.deviceId)];
      if (connected.every((d): d is string => d !== null)) elsewhere.push({ userId: member, skipDeviceIds: connected });
    }

    if (offline.length > 0 && (!large || (await this.coalesceAllows(message.roomId)))) {
      this.pushes.enqueue({ message, mode: "notify", recipients: offline.map((userId) => ({ userId })) });
    }
    if (elsewhere.length > 0) this.pushes.enqueue({ message, mode: "silent", recipients: elsewhere });
  }

  /** The message to [recipients]' sockets on this instance, except [origin] (it has its ack). */
  private deliverLocal(message: MsgFrame, recipients: string[], large: boolean, origin?: Connection) {
    const hint: ServerFrame = { type: "room_hint", roomId: message.roomId, seq: message.seq };
    for (const userId of recipients) {
      for (const c of this.online.get(userId) ?? []) {
        if (c === origin) continue;
        c.send(large && (c.v ?? 1) >= V3 && c.focusedRoom !== message.roomId ? hint : message);
      }
    }
  }

  /**
   * The users' sockets on other instances. When presence can't be read, nobody is reached there now: the bus is told
   * delivery failed, so the instances resync once it works again, and the users count as not connected (they get a
   * notification instead).
   */
  private async remoteSockets(userIds: string[]): Promise<Map<string, RemoteSocket[]>> {
    this.stats.lookupUsers.observe(userIds.length);
    try {
      return await this.stats.lookupSeconds.time(() => this.presence.remote(userIds));
    } catch (e) {
      this.stats.lookupFailures.inc();
      console.warn("presence lookup failed; delivering on this instance only", e);
      this.bus.deliveryFailed();
      return new Map();
    }
  }

  private async onClusterEvent(event: ClusterEvent): Promise<void> {
    switch (event.kind) {
      case "deliver":
        this.deliverLocal(event.message, event.recipients, event.large);
        return;
      case "close_user":
        this.closeLocal(event.userId, event.sid, event.exceptSid);
        return;
      case "rename":
        this.renameLocal(event.userId, event.displayName);
        return;
      case "user_deleted":
        this.tellDeletedLocal(event.userId, event.recipients);
        return;
      case "resync":
        this.stats.resyncs.inc({ trigger: "broadcast" });
        await this.recover(event.sinceMs);
        return;
    }
  }

  /**
   * This instance's own subscription had a gap. Only another instance can have published something it missed: when
   * none was live since then (a single instance with Redis), nothing was lost, since its own sockets are reached
   * directly, so there is nothing to resync. Redis may just have restarted empty, before the others' heartbeats are
   * back, so a "none" is checked again after one heartbeat. If presence can't be read, it resyncs (the safe side).
   */
  private async recoverAfterGap(sinceMs: number): Promise<void> {
    const othersMayHavePublished = async () => {
      try {
        if (await this.presence.othersLiveSince(sinceMs)) return true;
        if (this.gapRecheckMs > 0) await new Promise((r) => setTimeout(r, this.gapRecheckMs).unref());
        return await this.presence.othersLiveSince(sinceMs);
      } catch {
        return true;
      }
    };
    if (!(await othersMayHavePublished())) {
      this.stats.resyncsSkipped.inc();
      console.warn("cluster: no other instance since the gap; nothing to resync");
      return;
    }
    this.stats.resyncs.inc({ trigger: "gap" });
    await this.recover(sinceMs);
  }

  /**
   * Live messages since [sinceMs] may not have reached this instance's sockets (see ClusterBus). Each socket is told
   * which of its rooms got messages since then, in the form its app understands:
   *
   *   v5      one `resync` frame: the rooms and the first seq that may be missing; the app syncs them from before it
   *   v3, v4  a `room_hint` per message (at most RESYNC_HINTS_PER_ROOM per room): the app syncs from before the lowest
   *           one it doesn't have
   *   v1, v2  the socket is closed (CLOSE_RESYNC); the app reconnects and syncs
   *
   * A socket whose hello hasn't come yet is left alone: its sync, still to come, reads the stored messages.
   *
   * A gap usually hits every instance at once (Redis restarted), and every socket told syncs right away: so beyond
   * [resyncPerSecond] sockets, each one's turn is a random time within count / resyncPerSecond seconds (capped at
   * [resyncMaxSpreadMs]), which keeps the database load flat. What to send is read once, now; a socket that closed
   * before its turn is skipped. Nothing is lost while waiting: the messages are stored, and opening a room syncs it.
   */
  async recover(sinceMs: number): Promise<void> {
    const users = [...this.online.keys()];
    if (users.length === 0) return;
    const missed = await this.store.missedSince(users, sinceMs, RESYNC_HINTS_PER_ROOM);
    const byUser = new Map<string, typeof missed>();
    for (const room of missed) byUser.set(room.userId, [...(byUser.get(room.userId) ?? []), room]);
    const turns: { conn: Connection; rooms: typeof missed }[] = [];
    for (const [userId, rooms] of byUser) {
      for (const conn of this.online.get(userId) ?? []) if (conn.v !== undefined) turns.push({ conn, rooms });
    }
    if (turns.length === 0) return;
    const spreadMs =
      turns.length <= this.resyncPerSecond
        ? 0
        : Math.min(this.resyncMaxSpreadMs, Math.ceil((turns.length / this.resyncPerSecond) * 1_000));
    for (const turn of turns) {
      if (spreadMs === 0) {
        this.resyncOne(turn.conn, turn.rooms);
        continue;
      }
      const timer = setTimeout(() => {
        this.pendingResyncs.delete(timer);
        this.resyncOne(turn.conn, turn.rooms);
      }, Math.floor(this.random() * spreadMs));
      timer.unref();
      this.pendingResyncs.add(timer);
    }
    const over = spreadMs > 0 ? ` over ${Math.round(spreadMs / 1_000)} s` : "";
    console.warn(`cluster: resyncing ${turns.length} sockets (${missed.length} user rooms)${over} since ${new Date(sinceMs).toISOString()}`);
  }

  private resyncOne(conn: Connection, rooms: MissedRoom[]): void {
    if (!conn.userId || !this.online.get(conn.userId)?.has(conn)) return; // closed before its turn
    const form = (conn.v ?? 0) >= V5 ? "resync" : (conn.v ?? 0) >= V3 ? "hints" : "close";
    this.stats.resyncSockets.inc({ form });
    if ((conn.v ?? 0) >= V5) {
      conn.send({ type: "resync", rooms: rooms.map((r) => ({ roomId: r.roomId, fromSeq: r.seqs[0] })) });
    } else if ((conn.v ?? 0) >= V3) {
      for (const r of rooms) for (const seq of r.seqs) conn.send({ type: "room_hint", roomId: r.roomId, seq });
    } else {
      conn.close(CLOSE_RESYNC, "resync");
    }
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
