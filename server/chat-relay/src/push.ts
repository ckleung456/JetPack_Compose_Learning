import type { Device } from "./store.js";
import type { MsgFrame } from "./protocol.js";

/** Sends data-only pushes. Returns the tokens the push service says are no longer valid, to forget them. */
export interface PushSender {
  send(devices: Device[], message: MsgFrame): Promise<string[]>;
}

/** The data payload; the app's ChatPushPayload reads the same keys. All values are strings for FCM and HMS. */
export function pushData(m: MsgFrame): Record<string, string> {
  return {
    type: "chat_msg",
    id: m.id,
    roomId: m.roomId,
    roomName: m.roomName,
    senderId: m.senderId,
    senderName: m.senderName,
    // Push payloads are limited to ~4KB; the full text arrives with the next sync anyway.
    text: m.text.length > 1000 ? m.text.slice(0, 1000) + "…" : m.text,
    sentAt: String(m.sentAt),
  };
}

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

  async send(devices: Device[], message: MsgFrame): Promise<string[]> {
    if (devices.length === 0) return [];
    const messaging = await this.messaging;
    const tokens = devices.map((d) => d.token);
    const result = await messaging.sendEachForMulticast({
      tokens,
      data: pushData(message),
      android: { priority: "high", collapseKey: message.roomId },
    });
    return result.responses.flatMap((r, i) =>
      !r.success &&
      ["messaging/registration-token-not-registered", "messaging/invalid-registration-token"].includes(r.error?.code ?? "")
        ? [tokens[i]]
        : []
    );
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

  async send(devices: Device[], message: MsgFrame): Promise<string[]> {
    if (devices.length === 0) return [];
    const res = await fetch(`https://push-api.cloud.huawei.com/v1/${this.appId}/messages:send`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: `Bearer ${await this.token()}` },
      body: JSON.stringify({
        validate_only: false,
        message: {
          // HMS data messages carry a JSON string; RemoteMessage.getDataOfMap() turns it back into a map.
          data: JSON.stringify(pushData(message)),
          android: { urgency: "HIGH", collapse_key: -1 },
          token: devices.map((d) => d.token),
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

/** Routes each device to the sender for its provider. A provider without credentials is skipped. */
export class RoutingPushSender implements PushSender {
  constructor(private readonly senders: Partial<Record<Device["provider"], PushSender>>) {}

  async send(devices: Device[], message: MsgFrame): Promise<string[]> {
    const byProvider = new Map<Device["provider"], Device[]>();
    for (const d of devices) byProvider.set(d.provider, [...(byProvider.get(d.provider) ?? []), d]);
    const results = await Promise.all(
      [...byProvider].map(async ([provider, list]) => {
        const sender = this.senders[provider];
        if (!sender) return [];
        try {
          return await sender.send(list, message);
        } catch (e) {
          console.warn(`${provider} push failed`, e);
          return [];
        }
      })
    );
    return results.flat();
  }
}
