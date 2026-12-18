/**
 * Wire protocol shared with the Android app (features/feature-chat/.../model/network/ChatFrames.kt).
 * Every frame is a JSON object with a "type". Version 1. Unknown types are ignored by both sides.
 */

/** Push channels a device can register: FCM (Google), HMS (Huawei), JPush (Xiaomi/OPPO/vivo/Honor/Meizu in China). */
export const PUSH_PROVIDERS = ["fcm", "hms", "jpush"] as const;
export type PushProviderName = (typeof PUSH_PROVIDERS)[number];

export interface RoomDto {
  roomId: string;
  roomName: string;
}

export type ClientFrame =
  | { type: "hello"; userId: string; name: string; rooms: RoomDto[]; v?: number }
  | { type: "join"; roomId: string; roomName: string }
  | { type: "leave"; roomId: string }
  | { type: "send"; id: string; roomId: string; roomName: string; senderName: string; text: string; sentAt: number }
  | { type: "search"; reqId: string; q: string }
  | { type: "create"; reqId: string; roomId: string; roomName: string }
  | { type: "sync"; rooms: { roomId: string; since: number }[] }
  | { type: "register_push"; provider: string; token: string };

export interface MsgFrame {
  type: "msg";
  id: string;
  roomId: string;
  roomName: string;
  senderId: string;
  senderName: string;
  text: string;
  sentAt: number;
}

export type ServerFrame =
  | MsgFrame
  | { type: "ack"; id: string; sentAt: number }
  | { type: "search_result"; reqId: string; rooms: RoomDto[] }
  | { type: "create_result"; reqId: string; created: boolean; room: RoomDto }
  | { type: "error"; reqId?: string; code: string; message?: string };

export const LIMITS = {
  idLength: 64,
  roomNameLength: 40,
  senderNameLength: 24,
  textLength: 4000,
  roomsPerHello: 500,
  searchResults: 20,
  syncMessagesPerRoom: 200,
} as const;

/** Same rule as the app's RoomNames: trimmed, whitespace collapsed, lowercased. */
export function toRoomId(name: string): string {
  return cleanRoomName(name).toLowerCase();
}

export function cleanRoomName(name: string): string {
  return name.trim().replace(/\s+/g, " ");
}

const isString = (v: unknown, max: number): v is string => typeof v === "string" && v.length > 0 && v.length <= max;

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
      return isString(f.userId, LIMITS.idLength) &&
        typeof f.name === "string" &&
        f.name.length <= LIMITS.senderNameLength &&
        Array.isArray(f.rooms) &&
        f.rooms.length <= LIMITS.roomsPerHello &&
        f.rooms.every(isRoom)
        ? f
        : null;
    case "join":
      return isRoom(f) ? f : null;
    case "leave":
      return isString(f.roomId, LIMITS.roomNameLength) ? f : null;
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
        f.rooms.every((c: any) => isString(c?.roomId, LIMITS.roomNameLength) && typeof c?.since === "number")
        ? f
        : null;
    case "register_push":
      return PUSH_PROVIDERS.includes(f.provider) && isString(f.token, 4096) ? f : null;
    default:
      return null;
  }
}
