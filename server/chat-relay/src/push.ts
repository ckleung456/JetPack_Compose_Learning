import type { Device } from "./store/types.js";
import type { MsgFrame } from "./protocol.js";

export interface PushOptions {
  /**
   * The user is using the app on another device: the app stores the message (so this device is up to date when
   * opened) without showing a notification. Only data-message channels can do this; JPush can't (see JPushSender).
   */
  silent?: boolean;
}

/** Sends data-only pushes. Returns the tokens the push service says are no longer valid, to forget them. */
export interface PushSender {
  send(devices: Device[], message: MsgFrame, options?: PushOptions): Promise<string[]>;
}

/** Providers that can deliver a silent (data-only, no notification) push. */
export const SILENT_PUSH_PROVIDERS: ReadonlySet<Device["provider"]> = new Set(["fcm", "hms"]);

/**
 * The data payload; the app's ChatPushPayload reads the same keys. All values are strings for FCM and HMS.
 * Push payloads are limited to about 4KB, so the text is cut to [maxText] characters; the full text arrives with the
 * next sync anyway. `silent: "1"` tells the app not to notify.
 */
export function pushData(m: MsgFrame, maxText = 1000, silent = false): Record<string, string> {
  return {
    type: "chat_msg",
    id: m.id,
    roomId: m.roomId,
    roomName: m.roomName,
    senderId: m.senderId,
    senderName: m.senderName,
    text: truncate(m.text, maxText),
    sentAt: String(m.sentAt),
    seq: String(m.seq),
    ...(silent ? { silent: "1" } : {}),
  };
}

function truncate(text: string, max: number): string {
  return text.length > max ? text.slice(0, max) + "…" : text;
}

/** Splits [items] into lists of at most [size]. */
export function chunk<T>(items: T[], size: number): T[][] {
  const chunks: T[][] = [];
  for (let i = 0; i < items.length; i += size) chunks.push(items.slice(i, i + size));
  return chunks;
}

/** Runs [task] over [items] with at most [concurrency] in flight; results keep the order of [items]. */
export async function mapLimit<T, R>(items: T[], concurrency: number, task: (item: T) => Promise<R>): Promise<R[]> {
  const results = new Array<R>(items.length);
  let next = 0;
  const worker = async () => {
    while (next < items.length) {
      const i = next++;
      results[i] = await task(items[i]);
    }
  };
  await Promise.all(Array.from({ length: Math.min(concurrency, items.length) }, worker));
  return results;
}

/** sendEachForMulticast takes at most 500 tokens. */
const FCM_MAX_TOKENS = 500;
/** Push Kit's messages:send takes at most 1000 tokens. */
const HMS_MAX_TOKENS = 1000;
/** JPush is one request per device; this many at a time. */
const JPUSH_CONCURRENCY = 20;

/** Firebase Cloud Messaging through firebase-admin. Credentials come from GOOGLE_APPLICATION_CREDENTIALS. */
export class FcmSender implements PushSender {
  private messaging: Promise<import("firebase-admin/messaging").Messaging>;

  constructor() {
    this.messaging = (async () => {
      const { initializeApp, applicationDefault } = await import("firebase-admin/app");
      const { getMessaging } = await import("firebase-admin/messaging");
      return getMessaging(initializeApp({ credential: applicationDefault() }));
    })();
  }

  async send(devices: Device[], message: MsgFrame, options: PushOptions = {}): Promise<string[]> {
    if (devices.length === 0) return [];
    const messaging = await this.messaging;
    const batches = chunk(
      devices.map((d) => d.token),
      FCM_MAX_TOKENS
    );
    const invalid = await Promise.all(
      batches.map(async (tokens) => {
        const result = await messaging.sendEachForMulticast({
          tokens,
          data: pushData(message, undefined, options.silent),
          // A silent push shows nothing, so it doesn't need (or deserve) high priority.
          android: { priority: options.silent ? "normal" : "high", collapseKey: message.roomId },
        });
        return result.responses.flatMap((r, i) =>
          !r.success &&
          ["messaging/registration-token-not-registered", "messaging/invalid-registration-token"].includes(r.error?.code ?? "")
            ? [tokens[i]]
            : []
        );
      })
    );
    return invalid.flat();
  }
}

/** Huawei Push Kit REST API (v1), for Huawei phones without Google Play services. */
export class HmsSender implements PushSender {
  private accessToken?: { value: string; expiresAt: number };

  constructor(private readonly appId: string, private readonly clientSecret: string) {}

  private async token(): Promise<string> {
    if (this.accessToken && this.accessToken.expiresAt > Date.now() + 60_000) return this.accessToken.value;
    const res = await fetch("https://oauth-login.cloud.huawei.com/oauth2/v3/token", {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({
        grant_type: "client_credentials",
        client_id: this.appId,
        client_secret: this.clientSecret,
      }),
    });
    if (!res.ok) throw new Error(`HMS auth failed: ${res.status}`);
    const body = (await res.json()) as { access_token: string; expires_in: number };
    this.accessToken = { value: body.access_token, expiresAt: Date.now() + body.expires_in * 1000 };
    return body.access_token;
  }

  async send(devices: Device[], message: MsgFrame, options: PushOptions = {}): Promise<string[]> {
    if (devices.length === 0) return [];
    const batches = chunk(
      devices.map((d) => d.token),
      HMS_MAX_TOKENS
    );
    return (await Promise.all(batches.map((tokens) => this.sendBatch(tokens, message, options)))).flat();
  }

  private async sendBatch(tokens: string[], message: MsgFrame, options: PushOptions): Promise<string[]> {
    const res = await fetch(`https://push-api.cloud.huawei.com/v1/${this.appId}/messages:send`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: `Bearer ${await this.token()}` },
      body: JSON.stringify({
        validate_only: false,
        message: {
          // HMS data messages carry a JSON string; RemoteMessage.getDataOfMap() turns it back into a map.
          data: JSON.stringify(pushData(message, undefined, options.silent)),
          android: { urgency: options.silent ? "NORMAL" : "HIGH", collapse_key: -1 },
          token: tokens,
        },
      }),
    });
    const body = (await res.json().catch(() => ({}))) as { code?: string; msg?: string };
    // 80000000 = all sent; 80100000 = some tokens invalid (listed in msg); others are request errors.
    if (body.code === "80100000" && body.msg) {
      try {
        return (JSON.parse(body.msg).illegal_tokens as string[]) ?? [];
      } catch {
        return [];
      }
    }
    if (body.code !== "80000000") console.warn(`HMS push failed: ${res.status} ${body.code} ${body.msg}`);
    return [];
  }
}

export interface JPushOptions {
  appKey: string;
  masterSecret: string;
  /** The Android app's package (applicationId), for the intent that opens the room when the notification is tapped. */
  androidPackage: string;
  /** Notification channel ids registered in the Xiaomi / OPPO consoles for private (IM) messages, if any. */
  xiaomiChannelId?: string;
  oppoChannelId?: string;
  /** For tests. */
  fetch?: typeof fetch;
}

/** The app's ChatDeepLink.EXTRA_ROOM_ID; MainActivity opens this room. */
const EXTRA_ROOM_ID = "com.example.feature.chat.EXTRA_ROOM_ID";
/** JPush: "no push target matches", e.g. a registration id that isn't (or is no longer) registered for this AppKey. */
const JPUSH_NO_TARGET = 1011;
/** Kept small: a JPush Android notification plus its extras must fit in 4000 bytes, and CJK text is 3 bytes a char. */
const JPUSH_MAX_TEXT = 300;

/**
 * JPush REST API (v3), for Xiaomi, OPPO, vivo, Honor and Meizu phones in mainland China, which have neither Google Play
 * services nor HMS. JPush delivers through each brand's own push channel, which only carries *notifications* while the
 * app is closed, so this sends a notification (title = room, text = "sender: message") with the chat payload in its
 * extras. Tapping it opens MainActivity on the room through an explicit intent URI. If the app is running, JPush hands
 * the extras to the app, which stores the message without notifying twice.
 */
export class JPushSender implements PushSender {
  private readonly auth: string;
  private readonly fetch: typeof fetch;

  constructor(private readonly options: JPushOptions) {
    this.auth = "Basic " + Buffer.from(`${options.appKey}:${options.masterSecret}`).toString("base64");
    this.fetch = options.fetch ?? fetch;
  }

  /**
   * One request per device, so a "no such target" error can be traced back to the token that caused it. JPush always
   * shows a notification, so silent pushes are not sent at all.
   */
  async send(devices: Device[], message: MsgFrame, options: PushOptions = {}): Promise<string[]> {
    if (options.silent) return [];
    const results = await mapLimit(devices, JPUSH_CONCURRENCY, (d) => this.sendOne(d.token, message));
    return devices.filter((_, i) => results[i] === "invalid").map((d) => d.token);
  }

  /** The request body for one registration id. Exposed for tests. */
  body(registrationId: string, m: MsgFrame): object {
    const { androidPackage, xiaomiChannelId, oppoChannelId } = this.options;
    const thirdPartyChannel: Record<string, object> = {
      // vivo: 1 = a system/private message (0 would be marketing, with a low daily quota).
      vivo: { classification: 1 },
    };
    if (xiaomiChannelId) thirdPartyChannel.xiaomi = { channel_id: xiaomiChannelId };
    if (oppoChannelId) thirdPartyChannel.oppo = { channel_id: oppoChannelId };
    return {
      platform: "android",
      audience: { registration_id: [registrationId] },
      notification: {
        android: {
          title: m.roomName,
          alert: truncate(`${m.senderName}: ${m.text}`, 100),
          extras: pushData(m, JPUSH_MAX_TEXT),
          intent: { url: openRoomIntent(androidPackage, m.roomId) },
        },
      },
      options: { time_to_live: 86_400, third_party_channel: thirdPartyChannel },
    };
  }

  private async sendOne(registrationId: string, m: MsgFrame): Promise<"sent" | "invalid" | "failed"> {
    const res = await this.fetch("https://api.jpush.cn/v3/push", {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: this.auth },
      body: JSON.stringify(this.body(registrationId, m)),
    });
    if (res.ok) return "sent";
    const body = (await res.json().catch(() => ({}))) as { error?: { code?: number; message?: string } };
    if (body.error?.code === JPUSH_NO_TARGET) return "invalid";
    console.warn(`JPush push failed: ${res.status} ${body.error?.code} ${body.error?.message}`);
    return "failed";
  }
}

/**
 * An Android intent URI (Intent.parseUri) that opens the app's MainActivity on a room. The action matches an intent
 * filter in the app's manifest (OPPO's channel requires one); NEW_TASK | CLEAR_TOP reuses the running activity.
 */
export function openRoomIntent(androidPackage: string, roomId: string): string {
  return (
    `intent:#Intent;action=${androidPackage}.action.OPEN_CHAT_ROOM;` +
    `component=${androidPackage}/${androidPackage}.MainActivity;launchFlags=0x14000000;` +
    `S.${EXTRA_ROOM_ID}=${encodeURIComponent(roomId)};end`
  );
}

/** Routes each device to the sender for its provider. A provider without credentials is skipped. */
export class RoutingPushSender implements PushSender {
  constructor(private readonly senders: Partial<Record<Device["provider"], PushSender>>) {}

  async send(devices: Device[], message: MsgFrame, options: PushOptions = {}): Promise<string[]> {
    const byProvider = new Map<Device["provider"], Device[]>();
    for (const d of devices) {
      const list = byProvider.get(d.provider);
      if (list) list.push(d);
      else byProvider.set(d.provider, [d]);
    }
    const results = await Promise.all(
      [...byProvider].map(async ([provider, list]) => {
        const sender = this.senders[provider];
        if (!sender) return [];
        try {
          return await sender.send(list, message, options);
        } catch (e) {
          console.warn(`${provider} push failed`, e);
          return [];
        }
      })
    );
    return results.flat();
  }
}
