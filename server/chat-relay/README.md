# chat-relay

The server behind the app's chat (`features/feature-chat`). It:

- runs the WebSocket the app connects to while it's in the foreground (`/ws`);
- keeps rooms, members and the last 500 messages per room in SQLite, so apps catch up after being offline and
  room search / "name already taken" are answered authoritatively;
- sends a push (FCM, HMS Push Kit for Huawei phones without Google Play services, or JPush for Xiaomi/OPPO/vivo/Honor/Meizu phones in mainland China) to members who have
  no open connection, i.e. whose app is in the background or closed.

The wire protocol is documented in `src/protocol.ts` and mirrored by the app's `ChatFrames.kt`.

## Run locally

Requires Node 22.13+ (for the built-in `node:sqlite`).

```sh
npm install
cp .env.example .env    # optional: port, database path, push credentials
npm run dev             # ws://localhost:8080/ws
npm test

# In another terminal: a second chat user that joins a room and sends what you type
npm run peer -- --room "Test" --name Alex
```

`npm run dev`, `npm start` and `npm run peer` read `.env` when it exists (`node --env-file-if-exists`).

The Android emulator reaches the server at `ws://10.0.2.2:8080/ws`, which is the app's default `CHAT_RELAY_WS_URL`. For a phone on USB:
1. Run `adb reverse tcp:8080 tcp:8080`.
2. Set `CHAT_RELAY_WS_URL=ws://localhost:8080/ws` in the app's `local.properties`.

The full step-by-step guide is in [docs/features/chat.md](../../docs/features/chat.md#testing-locally-with-the-relay-server).

## Deploy

```sh
docker build -t chat-relay .
docker run -p 8080:8080 -v chat-data:/data --env-file .env chat-relay
```

Put it behind TLS (any reverse proxy or a platform that terminates HTTPS) and set the app's
`CHAT_RELAY_WS_URL=wss://your-host/ws` in `local.properties`. The proxy must allow WebSocket upgrades and an idle
timeout above the app's 20 s ping interval.

**Mainland China:** FCM is not reachable from devices in mainland China; those Huawei phones use HMS Push Kit, which
this server calls. The app's WebSocket must also be reachable from China, so host the server where it is (for example
Hong Kong, or a mainland region with an ICP filing). Other Chinese brands (Xiaomi, OPPO, vivo, Honor, Meizu) are reached
through JPush, which routes each push through that brand's own channel; see
[Push in mainland China](../../docs/features/chat.md#push-in-mainland-china-jpush).

## Push credentials

| Variable | Where it comes from |
|---|---|
| `GOOGLE_APPLICATION_CREDENTIALS` | Firebase console → Project settings → Service accounts → generate a private key (JSON file path) |
| `HMS_APP_ID`, `HMS_CLIENT_SECRET` | AppGallery Connect → Project settings → App information (OAuth 2.0 client) |
| `JPUSH_APP_KEY`, `JPUSH_MASTER_SECRET` | JPush console → the app → Settings. Vendor keys are entered in the JPush console, not here |
| `ANDROID_PACKAGE` | The app's applicationId (default `com.example.myapplication`), for the notification's open-room intent |
| `JPUSH_XIAOMI_CHANNEL_ID`, `JPUSH_OPPO_CHANNEL_ID` | Optional: IM/private-message channel ids approved in the Xiaomi / OPPO consoles |

## Limitations

- **No authentication.** A user is whatever `userId` the app says in `hello`, and rooms are public by design (the
  name is the id). Fine for a demo or trusted group; add an auth token to `hello` before exposing it widely.
- One device per user id (each app install generates its own id), one push token per user id.
- A single process holds the online connections; to run several instances, put connections behind a shared pub/sub
  (e.g. Redis) first.
