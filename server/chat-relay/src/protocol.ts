/**
 * Wire protocol shared with the Android app (features/feature-chat/.../model/network/ChatFrames.kt).
 * Every frame is a JSON object with a "type". Unknown types and fields are ignored by both sides.
 *
 * Version 2 (this server) adds, compatibly with version 1 clients:
 * - authentication on the WebSocket upgrade (`Authorization: Bearer <access token>`); the user id and display name
 *   then come from the account, and `hello.userId` / `hello.name` / `send.senderName` are ignored;
 * - a per-room sequence number `seq` on `msg` and `ack`, and `sync` cursors by `sinceSeq` (v1's `since` still works);
 * - `error` frames for a rate-limited `send`, carrying the message `id` and `retryAfterMs`.
 *
 * Version 3 adds, again compatibly (the server only sends the new frames to connections whose hello says v >= 3):
 * - `hello.deviceId`, so the server knows which of the user's installs are connected;
 * - `sync_done` after each room of a sync: how far the room is synced, and whether older messages were left out;
 * - `history` / `history_result`, to load messages before a seq (the part a truncated sync left out);
 * - `focus`, the room the app has on screen, and `room_hint`, sent instead of `msg` in large rooms the app isn't
 *   showing: "room X has messages up to seq S", which the app fetches with a sync.
 *
 * Version 4 adds `welcome`: the answer to a hello that says v >= 4, carrying the server's version, so the app knows it
 * may wait for answers to `join` and `leave` (an older server sends no welcome, and the app falls back to v3 behavior).
 *
 * Version 5 adds `resync`: "messages in these rooms may not have reached you live; sync each one again from before
 * [fromSeq]". With several server instances a live message can be lost between them (it is always stored first), and
 * an app moves its sync watermark on live messages, so it may already be past the one it missed. The app lowers the
 * room's watermark below [fromSeq] and syncs it. Apps before v5 get a `room_hint` per missed message instead (v3, v4)
 * or have their socket closed so they reconnect and sync (v1, v2); see Hub.recover.
 *
 * Also compatible, for any version: `join` and `leave` may carry a `reqId`. The server then answers with `join_result`
 * or `leave_result` once the change is stored, or with an `error` carrying that `reqId` if it failed, so the app knows
 * the server has the change. Without a `reqId` they stay fire-and-forget, as before. Any frame that fails on the
 * server is answered with an `internal` error carrying its `reqId` (and the message `id` for a `send`).
 */
export const PROTOCOL_VERSION = 5;

/** Push channels a device can register: FCM (Google), HMS (Huawei), JPush (Xiaomi/OPPO/vivo/Honor/Meizu in China). */
export const PUSH_PROVIDERS = ["fcm", "hms", "jpush"] as const;
export type PushProviderName = (typeof PUSH_PROVIDERS)[number];

export interface RoomDto {
  roomId: string;
  roomName: string;
}

export type SyncCursorDto = { roomId: string; sinceSeq: number } | { roomId: string; since: number };

export type ClientFrame =
  | { type: "hello"; userId?: string; name?: string; rooms: RoomDto[]; v?: number; deviceId?: string }
  | { type: "join"; roomId: string; roomName: string; reqId?: string }
  | { type: "leave"; roomId: string; reqId?: string }
  | { type: "send"; id: string; roomId: string; roomName: string; senderName: string; text: string; sentAt: number }
  | { type: "search"; reqId: string; q: string }
  | { type: "create"; reqId: string; roomId: string; roomName: string }
  | { type: "sync"; rooms: SyncCursorDto[] }
  | { type: "register_push"; provider: string; token: string }
  | { type: "history"; reqId: string; roomId: string; beforeSeq: number; limit?: number }
  | { type: "focus"; roomId: string | null };

export interface MsgFrame {
  type: "msg";
  id: string;
  roomId: string;
  roomName: string;
  senderId: string;
  senderName: string;
  text: string;
  /** Server time (ms), strictly increasing per server process. */
  sentAt: number;
  /** Position in the room, strictly increasing (may skip). Orders messages and is the v2 sync cursor. */
  seq: number;
  /** The sender's account was deleted since (sync and history only; the app labels it "Deleted user"). */
  senderDeleted?: true;
}

export type ServerFrame =
  | MsgFrame
  | { type: "ack"; id: string; sentAt: number; seq: number }
  | { type: "search_result"; reqId: string; rooms: RoomDto[] }
  | { type: "create_result"; reqId: string; created: boolean; room: RoomDto }
  | { type: "welcome"; v: number }
  | { type: "join_result"; reqId: string; room: RoomDto }
  | { type: "leave_result"; reqId: string; roomId: string }
  | { type: "error"; reqId?: string; id?: string; code: string; message?: string; retryAfterMs?: number }
  | SyncDoneFrame
  | { type: "history_result"; reqId: string; roomId: string; messages: MsgFrame[]; hasMore: boolean }
  | { type: "room_hint"; roomId: string; seq: number }
  /** v5: sync these rooms again, from before [fromSeq] (live messages from that seq on may not have arrived). */
  | { type: "resync"; rooms: { roomId: string; fromSeq: number }[] }
  /** Account [userId] was deleted: label the messages it sent "Deleted user". Sent to its rooms' connected members. */
  | { type: "user_deleted"; userId: string };

/**
 * Ends one room of a sync. [upToSeq]: the room is complete up to here for this connection (also when no messages
 * came, so seq gaps don't hold the cursor back). [truncated]: more messages were missed than a sync returns; the ones
 * before [oldestSeq] were left out and can be loaded with `history`.
 */
export interface SyncDoneFrame {
  type: "sync_done";
  roomId: string;
  upToSeq: number;
  truncated: boolean;
  oldestSeq?: number;
  /** Accounts that were in the room and have been deleted, so an app that missed user_deleted labels its copies. */
  deletedSenders?: string[];
}

export const LIMITS = {
  idLength: 64,
  roomNameLength: 40,
  senderNameLength: 24,
  textLength: 4000,
  roomsPerHello: 500,
  /** Rooms one user can be in at once (the same as a hello can list). */
  membershipsPerUser: 500,
  searchResults: 20,
  syncMessagesPerRoom: 200,
  historyMessages: 100,
} as const;

/**
 * Invisible characters taken out of names (rooms and people), so two names that look the same are the same:
 * control characters, text-direction overrides and marks (they can make a name display backwards), zero-width space,
 * word joiner and invisible operators, soft hyphen, BOM, and other format characters with no visible use in a name.
 *
 * Kept on purpose, because emoji and some scripts need them: the zero-width joiner U+200D (👨‍👩‍👧, 🏳️‍🌈), the
 * non-joiner U+200C (Persian, Indic scripts), variation selectors (❤️), skin tones, and tag characters U+E0020-E007F
 * (subdivision flags such as 🏴󠁧󠁢󠁥󠁮󠁧󠁿).
 *
 * The app's RoomNames has the same rule; test/fixtures/names.json runs against both.
 */
const INVISIBLE =
  /[\u0000-\u0008\u000E-\u001F\u007F-\u009F\u00AD\u061C\u180E\u200B\u200E\u200F\u202A-\u202E\u2060-\u2064\u2066-\u206F\uFEFF\uFFF9-\uFFFB]/g;
/**
 * Whitespace, spelled out rather than \s: the app (Kotlin/Java regex) and the server must agree on it exactly, and
 * their \s differ. Tab, line breaks, the Unicode spaces (no-break, en/em, ideographic...) and line/paragraph separators.
 */
const WHITESPACE = /[\u0009-\u000D\u0020\u0085\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000]+/g;

/** A name as shown: invisible characters removed, whitespace runs made one space, trimmed. */
export function cleanName(name: string): string {
  return name.replace(INVISIBLE, "").replace(WHITESPACE, " ").trim();
}

/** Same rule as the app's RoomNames: the cleaned name, lowercased. */
export function toRoomId(name: string): string {
  return cleanRoomName(name).toLowerCase();
}

export function cleanRoomName(name: string): string {
  return cleanName(name);
}

const isString = (v: unknown, max: number): v is string => typeof v === "string" && v.length > 0 && v.length <= max;

const isOptionalReqId = (v: unknown): boolean => v === undefined || v === null || isString(v, LIMITS.idLength);

function isRoom(v: unknown): boolean {
  const r = v as RoomDto;
  return (
    typeof r === "object" &&
    r !== null &&
    isString(r.roomId, LIMITS.roomNameLength) &&
    isString(r.roomName, LIMITS.roomNameLength) &&
    toRoomId(r.roomName) === r.roomId
  );
}

/** Parses and validates a frame from a client. Returns null for anything malformed or unknown. */
export function parseClientFrame(text: string): ClientFrame | null {
  let f: any;
  try {
    f = JSON.parse(text);
  } catch {
    return null;
  }
  if (typeof f !== "object" || f === null) return null;
  switch (f.type) {
    case "hello":
      // userId/name are optional: an authenticated connection takes both from the account.
      return (f.userId === undefined || isString(f.userId, LIMITS.idLength)) &&
        (f.deviceId === undefined || f.deviceId === null || isString(f.deviceId, LIMITS.idLength)) &&
        (f.name === undefined || (typeof f.name === "string" && f.name.length <= LIMITS.senderNameLength)) &&
        Array.isArray(f.rooms) &&
        f.rooms.length <= LIMITS.roomsPerHello &&
        f.rooms.every(isRoom)
        ? f
        : null;
    case "join":
      return isRoom(f) && isOptionalReqId(f.reqId) ? f : null;
    case "leave":
      return isString(f.roomId, LIMITS.roomNameLength) && isOptionalReqId(f.reqId) ? f : null;
    case "send":
      return isString(f.id, LIMITS.idLength) &&
        isRoom(f) &&
        typeof f.senderName === "string" &&
        f.senderName.length <= LIMITS.senderNameLength &&
        isString(f.text, LIMITS.textLength) &&
        typeof f.sentAt === "number"
        ? f
        : null;
    case "search":
      return isString(f.reqId, LIMITS.idLength) && typeof f.q === "string" && f.q.length <= LIMITS.roomNameLength
        ? f
        : null;
    case "create":
      return isString(f.reqId, LIMITS.idLength) && isRoom(f) ? f : null;
    case "sync":
      return Array.isArray(f.rooms) &&
        f.rooms.length <= LIMITS.roomsPerHello &&
        f.rooms.every(
          (c: any) =>
            isString(c?.roomId, LIMITS.roomNameLength) &&
            (Number.isSafeInteger(c?.sinceSeq) || typeof c?.since === "number")
        )
        ? f
        : null;
    case "register_push":
      return PUSH_PROVIDERS.includes(f.provider) && isString(f.token, 4096) ? f : null;
    case "history":
      return isString(f.reqId, LIMITS.idLength) &&
        isString(f.roomId, LIMITS.roomNameLength) &&
        Number.isSafeInteger(f.beforeSeq) &&
        (f.limit === undefined || f.limit === null || (Number.isSafeInteger(f.limit) && f.limit > 0))
        ? f
        : null;
    case "focus":
      return f.roomId === null || f.roomId === undefined || isString(f.roomId, LIMITS.roomNameLength)
        ? { type: "focus", roomId: f.roomId ?? null }
        : null;
    default:
      return null;
  }
}
