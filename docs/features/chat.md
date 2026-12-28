# Chat (rooms, real-time messages, background push)

[← Back to README](../../README.md)

A second floating button, above the assistant's, opens the chat. With the server, users are signed in to their account (see [Auth](auth.md)) and chat under the display name they chose when registering. Without it, chat works as it did before accounts: see [Without the server](#without-the-server). They create, search for and join rooms by name, and chat with anyone else in the room on another device. The button shows the number of unread messages across all rooms; the badge goes away once everything is read.

**To try it on your computer**, see [Testing locally with the relay server](#testing-locally-with-the-relay-server). It takes three commands and no third-party accounts: you register an account in the app against your local server.

| What | How it behaves |
| --- | --- |
| Your name | With the server, the account's display name, chosen at registration. Without it, a name asked for the first time chat opens (required: leaving the prompt leaves chat). Change it from the person icon → **Edit name** (`PATCH /v1/me`); the new name shows everywhere in the app and on every device. Others see it next to your messages. The account id marks "your" messages, so they stay yours on every device you sign in on. |
| Sign out | Server mode only. The person icon → **Sign out** (this device) or **Sign out of all devices** (every session of the account ends; the other devices land on the sign-in screen at their next request or reconnect, and get no more notifications from then on). Signing out deletes the chat rooms and messages stored on this device; they come back from the server after you sign in again and rejoin. |
| Room list | Joined rooms, most recently active first, with the last message, its time and an unread badge. Long-press a room → **Delete** → confirm. Deleting leaves the room and removes it and its messages from this device only. The dialog stays busy until the server confirms the leave. |
| Pending joins and leaves | A join or leave counts as done only once the server confirms it. If it can't reach the server (offline, no answer within 5 s, or a server error), the room stays in the list marked **Not joined yet** or **Leaving didn't finish**, with a **Retry** button, and a message says why. It is tried again by itself on every reconnect (after the hello and catch-up), or right away with **Retry**. With the server, it is also finished in the background, even while the app is closed: a WorkManager job (`PendingRoomsWorker`) runs once there is a network, checks someone is still signed in (before each call), and sends it over REST (`PUT` / `DELETE /v1/rooms/{id}/membership`). It runs at most 5 times, with backoff from 30 s, then leaves the room pending for the next connection or **Retry**. It is queued when a join or leave stays pending, on app start if one is left from an earlier run, and when a push arrives for a room being left (the server still sends them, so a leave matters most); sign out and a mode switch cancel it. A 401 stops it if the session ended, else it tries later; a server without these routes (404) leaves it to the socket. None of these overlap (one join or leave per room at a time), and a connection's hello waits for a background call in flight, so it can't undo it. Each outcome is the room's own state: done, or still pending. Tapping a room whose join is pending also retries it, and opens the room once joined. A pending join can't be opened or sent to; a pending leave still receives messages, but without notifications. Deleting a room whose join is pending removes it at once (the server never had it). While a request is on its way, from a tap or a retry on reconnect, the row shows progress and ignores taps. With a server older than protocol v4 (no `welcome`), joins and leaves count as done once sent, as before; offline they are still kept pending and retried on reconnect. |
| New room | The name is the room's id ("Hiking Club", " hiking  club" and "HIKING CLUB" are the same room). If the name is taken, you're asked whether to join that room instead. |
| Search | Searches room names on the server as you type (joined rooms are marked **Open**, others **Join**; a room whose join is pending shows **Join**, which retries it). Offline, it shows matching rooms you've joined. |
| Room | Your messages on the right, everyone else's on the left with the sender's name at the start of a run (the bubble is the shared `ChatBubble` from `core:presentation`, also used by the assistant). Opening a room marks it read and clears its notification. |
| Failed messages | A message that can't be sent (offline, or no server ack within 10 s) stays in the room marked **Not sent** with a resend button. Messages still sending when the app was killed are marked failed on the next start. |
| Background | About 5 s after the app leaves the foreground, the socket closes. New messages then arrive as a push and show a notification that opens that room. The push comes from FCM, from HMS on Huawei phones without Google Play services, or from JPush on Xiaomi, OPPO, vivo, Honor and Meizu phones in mainland China. FCM and HMS pushes are also stored, so the badge is already right. When the app comes back it reconnects and catches up on anything it missed. |

## Why there is a relay server

`server/chat-relay` is a small Node service. It signs accounts in, hosts the WebSocket (opened with the account's access token), stores rooms, members and messages, numbers each room's messages, answers search and "name taken" authoritatively, and sends FCM/HMS/JPush pushes to every device of members who have no open connection. It uses Postgres and Redis when they are configured and SQLite and memory otherwise. See [server/chat-relay/README.md](../../server/chat-relay/README.md).

## How it fits together

```
ChatFab ──▶ ChatRoute.Rooms ──▶ ChatRoute.Room(id)          (Nav3 screens, pushed on the current tab)
   │              │                    │
   └── ViewModels (MVI: State / Action / Event, Root + Screen composables)
                  │
              use cases ──▶ ChatRepository (Room: chat_rooms, chat_messages)
                                │        ▲
             ChatRemoteDataSource        │ frames (msg, ack, ...)
                  │                      │
               ChatSocket (OkHttp WebSocket) ◀── ChatConnectionManager
                                                  (foreground + online → connected, backoff, 5 s background grace)
   PushManager (core:push) ──▶ FCM | HMS | JPush ──▶ PushMessageDispatcher ──▶ ChatPushHandler ──▶ Room + notification
```

- **Use cases**: every chat use case is a `FlowUseCase` (`core:shared-lib`), so ViewModels handle `Progress` / `Success` / `Failed` the same way as the other features.
  - **Streams** (`Observe…`) map repository data to UI models: room rows and message bubbles, with time labels from the injected `ChatClock`; whether the server is reachable; the unread total.
  - **Actions** emit once. A repository's typed `ChatError` becomes a `Failed` output with that same error, so `NameTaken` still carries the existing room.
  - **Logic that lives in use cases, not ViewModels:**
    - a room that disappears fails with `RoomNotFound`;
    - search skips the server for a blank query, and offline it succeeds with the matching joined rooms plus the reason;
    - display names are validated (`InvalidDisplayName`);
    - marking read and deleting also clear the room's notification.
- **Protocol (v5)**: JSON frames with a `type` (`hello`/`welcome`, `join`/`join_result`, `leave`/`leave_result`, `send`/`ack`, `msg`, `search`, `create`, `sync`/`sync_done`, `history`/`history_result`, `focus`, `room_hint`, `resync`, `user_deleted`, `error`). A v4 server answers the hello with `welcome`; the app then sends `join` and `leave` with a `reqId` and waits for the answer. With no `welcome` within 3 s (an older server) it sends them without one and counts them done once sent; a frame that fails on the server is answered with an `internal` error carrying its `reqId`, or the message `id` for a `send`. Defined in `ChatFrames.kt` and `server/chat-relay/src/protocol.ts`. Unknown types and fields are ignored by both sides. How the server delivers to online and offline members: [chat-relay README, Fan-out](../../server/chat-relay/README.md#fan-out).
- **Authentication**: the socket is opened with the `@AuthenticatedClient` from `core:auth`, so the upgrade request carries `Authorization: Bearer <access token>` and a 401 there is refreshed and retried. The server takes the user id and name from the token, not from `hello`. When the token expires the server closes the socket with code 4401; `ChatConnectionManager` reconnects as after any drop, and the interceptor refreshes the token first. The manager connects only while someone is signed in (or always, without the server), and signing out or switching mode disconnects at once. Push tokens are registered over REST (`PUT /v1/devices/{deviceId}`, by `DeviceRegistrar` in `feature-auth`), not on the socket.
- **Delivery**: a sent message is stored locally as `SENDING` with a client-made id. On `ack` it becomes `SENT` with the server's time and `seq`; otherwise it becomes `FAILED`. A send over the server's rate limit is answered with a `rate_limited` error and marked `FAILED` at once, so it can be resent. The same happens to a send that would create a new room over the room limits (below). The same id dedupes a message arriving via socket, sync and push.
- **Order and sync**: the server gives each message a per-room sequence number (`seq`: Redis `INCR`, persisted in the database). Rooms show messages by `seq`, with messages still being sent newest. On reconnect the app asks for each room's messages after its watermark (`syncedSeq`, sent as `sinceSeq`). Only `sync_done` and live socket messages (after the room's sync on that connection) move the watermark; a pushed message doesn't, because pushes can be coalesced or arrive out of order. With several server instances a live message can be lost between them while later ones arrive; the server then sends `resync` with the rooms and the first seq that may be missing, and the app moves those watermarks back to just before it and syncs them (live messages don't move them again until that sync is done). See [chat-relay README, Several instances](../../server/chat-relay/README.md#several-instances). After a long absence a sync returns the newest 200 messages and marks the rest as a gap. The room screen shows the newest 50 messages and adds 50 each time it is scrolled to the top: from the device while it has more, else from the server (`history`, with a loading row). While a gap is open, cached messages below it stay hidden, so the list ends at the gap rather than skipping it. In large rooms the app gets a `room_hint` instead of the message unless the room is on screen (`focus`), and syncs that room shortly after. A room with no numbered messages yet syncs by server time instead.
- **Silent pushes**: while the user is in the app on one device, their other installs get a data push with `silent=1`; the message is stored without a notification.
- **Notification taps**: `MainActivity` reads the room id extra (`ChatDeepLink.EXTRA_ROOM_ID`) from the launch intent and from `onNewIntent`, and hands it to `AppShellViewModel`. The view model turns it into back-stack steps, based on the screen the shell last reported:
  - from a tab screen, the room list and then the room, so Back leads to the list;
  - from the room list, just the room;
  - from another room, that room is replaced;
  - from the same room, nothing.

  `AppFeatureNavigation` runs the steps. Links are handled one at a time, in the order they were tapped. `MainActivity` stays exported (JPush starts it by its action), so any app can send it a room id: `OpenChatRoomUseCase` opens only rooms stored on this device and works out the back-stack steps (`JoinedChatRooms`, from `feature-chat-api`). Anything else (an unknown or malformed id, a room left since) just opens the app.
- **Names**: room and display names are cleaned by `Names.clean` (`core:domain`), the same rule as the server's: invisible characters out (control characters, text-direction overrides, zero-width space, soft hyphen, BOM...), whitespace runs made one space, trimmed. Emoji stay, with the joiners and selectors they are built from. A room's id is its cleaned name lowercased, and the server refuses a room whose id doesn't match its own, so both sides run `server/chat-relay/test/fixtures/names.json`. Whitespace is spelled out rather than `\s`, which means different things in Kotlin and JavaScript. Lengths count UTF-16 units on both sides, so an emoji like 👨‍👩‍👧 uses several of a name's characters.
- **Room limits**: a user can create 20 new rooms an hour and be in 500. Over them, creating or joining says "You've made a lot of new rooms…" or "You're in as many rooms as you can be…" (`ChatError.TooManyNewRooms`, `TooManyRooms`); a join stays pending with Retry. The background REST retry treats 429 as "try later" and 409 as refused.
- **Deleted accounts**: their messages keep the sender's name and show **Deleted user** under it. The server tells connected members (`user_deleted`), flags messages in later syncs and history (`senderDeleted`), and lists the room's deleted senders at the end of its sync (`sync_done.deletedSenders`), so a device that was offline labels the copies it has. Stored as `chat_messages.senderDeleted` (`MIGRATION_6_7`).
  <img src="../screenshots/chat-deleted-user.png" width="200" alt="A room with a deleted account's messages marked Deleted user under the name">
- **Membership**: every connection starts with `hello` carrying the full list of joined rooms, which replaces the server's list, so a room deleted while offline stops getting messages and pushes.
- **Storage**: entities and the DAO live in `feature-chat`. The app's `MyAppDatabase` (version 7) includes them with written migrations, so liked restaurants survive upgrades. `MIGRATION_3_4` adds `seq` and clears the chat tables, because rows from before accounts belong to an anonymous install id that no account owns. `ChatSignOutHook` clears them on sign out. `ChatModeChangeHook` clears them on a switch between the server and no server, because the two use different identities.
- **Push (`core:push`)**: `PushProviderSelector` picks the first configured channel the phone can use:
  1. FCM, when Google Play services are available.
  2. HMS, on Huawei phones.
  3. JPush, on phones with neither.
  4. Otherwise none.

  Firebase is initialized from `local.properties` values instead of `google-services.json`, and the HMS and JPush keys come from manifest placeholders, so the app builds and runs with no push setup at all. Features receive pushes through a Hilt `Set<PushMessageHandler>`.

  FCM and HMS pushes are data-only, so the app decides what to show. JPush pushes are notifications: see [Push in mainland China](#push-in-mainland-china-jpush).

## Testing locally with the relay server

The chat needs the relay server running. For development, run it on your own computer. No accounts or keys are needed. Push stays off, and everything else works.

### 1. Start the server

You need [Node.js](https://nodejs.org) **22.13 or newer**; check with `node -v`.

```sh
cd server/chat-relay
npm install        # first time only
npm run dev        # restarts itself when you edit src/
```

Wait until it prints `chat-relay listening on :8080 (REST /v1, WebSocket /ws)`. The line before it shows the modes, `Modes: db=sqlite redis=memory jwt=mock push=disabled auth=required`, which are the local stand-ins; that is expected. To run against Postgres and Redis instead, see [the server README](../../server/chat-relay/README.md#with-postgres-and-redis). To check that the server is up, open <http://localhost:8080/healthz> in a browser. It should answer `ok`. Leave this terminal open.

### 2. Point the app at the server

| Running the app on | What to do |
| --- | --- |
| **Android emulator** | Nothing. The defaults `AUTH_API_BASE_URL=http://10.0.2.2:8080/` and `CHAT_RELAY_WS_URL=ws://10.0.2.2:8080/ws` (in `local.defaults.properties`) already reach your computer. `10.0.2.2` is the emulator's address for the host machine. |
| **Phone over USB** | Run `adb reverse tcp:8080 tcp:8080`, so the phone's `localhost:8080` reaches your computer. Then add `AUTH_API_BASE_URL=http://localhost:8080/` and `CHAT_RELAY_WS_URL=ws://localhost:8080/ws` to `local.properties` and rebuild. Run `adb reverse` again each time you reconnect the phone. |
| **Phone on the same Wi-Fi** | Find your computer's local IP (e.g. `192.168.1.20`), then add `AUTH_API_BASE_URL=http://192.168.1.20:8080/` and `CHAT_RELAY_WS_URL=ws://192.168.1.20:8080/ws` to `local.properties` and rebuild. No cable needed; your computer's firewall must let port 8080 in. |

Debug builds may use plain `http://` and `ws://` only to `10.0.2.2`, `localhost`, `127.0.0.1`, and the host in your debug URLs. The build generates that list (`:app:generateDebugNetworkSecurityConfig`), and fails if a plain-HTTP host may be on the internet: it must be a private IP (`10.x`, `172.16–31.x`, `192.168.x`, `169.254.x`, or IPv6 `fc00::/7`, `fe80::/10`), loopback, or a name with no dot or ending in `.local`, `.lan`, `.home.arpa` or `.internal`. Staging and release builds need `https://` and `wss://`, and pin the server's keys (see [TLS and certificate pinning](auth.md#tls-and-certificate-pinning)). After you change `local.properties`, rebuild the app: the URLs are compiled into `BuildConfig`.

### 3. Run the app and open the chat

1. Install and start the debug build: run `./gradlew :app:installDebug`, or use the `app` run configuration in Android Studio.
2. On the sign-in screen tap **New here? Create an account**, and enter a display name, any email (for example `me@example.test`) and a password of 8 or more characters. You land on the app's first tab, still signed in after the app is killed.
3. Tap the **upper** floating button at the bottom right; the lower one is the assistant.
4. Tap **New room** and create a room, for example `Test`.

If the screen shows the offline banner, the app can't reach the server. See [Troubleshooting](#troubleshooting).

### 4. Add a second user

Chatting needs someone else in the room. You can either start a terminal user or use a second device.

**A terminal user** is the easiest. Open a second terminal:

```sh
cd server/chat-relay
npm run peer -- --room "Test" --name Alex
```

It signs in as `peer-alex@example.test` (registering on first use), joins the room, which it creates if needed, and prints the room's recent messages and every new one. Each line you type is sent as Alex. Press Ctrl+C to quit. Options:
- `--room`: the room name; it is matched the same way as in the app, ignoring case and extra spaces.
- `--name`: the sender name. The same name is the same account each time.
- `--server`: the server address; the default is `http://localhost:8080`.
- `--anonymous`: skip signing in, for a server started with `AUTH_REQUIRED=false`.

**A second emulator or phone** also works. Run the app there too, then use **Search** to find `Test` and join it.

### 5. Things to try

| Check | How |
| --- | --- |
| Left/right bubbles | Type in the peer terminal: Alex's messages appear on the left with the name, yours on the right. |
| Unread badge | Go back to any tab and send a few lines from the peer. The chat button and the room row show the count. Open the room and both badges disappear. |
| Name taken → join | In the app, create a room named `test` or `TEST ` while `Test` exists. You are asked whether to join it. |
| Search | Run `npm run peer -- --room "Book Club" --name Sam`. In the app, tap **Search** and type `boo`. |
| Resend | Stop the server with Ctrl+C in its terminal and send a message. After about 10 s it shows **Not sent** with a resend button. Start the server again with `npm run dev`, wait for the offline banner to go away, then tap resend. |
| Catch-up after background | Press Home, wait more than 5 s (the socket closes), send from the peer, then reopen the app. The messages and the badge are there. Without push credentials no notification is shown; that needs the [push setup](#push-setup-optional). |
| Delete | Long-press a room → **Delete** → confirm. |
| Pending join and leave | Search for a room you haven't joined, then stop the server (or turn on airplane mode on the emulator) and tap **Join**: the room shows **Not joined yet** with **Retry**. Long-press a joined room → **Delete**: it shows **Leaving didn't finish**. Turn airplane mode off and wait: once the offline banner goes away, both are settled without a tap (the joined room shows normally, the left one disappears). To see the background retry, press Home before turning airplane mode off: the job finishes them over REST while the app is in the background (check the server's members, or `adb shell dumpsys jobscheduler | grep chat`). With the default in-memory sessions, restarting the server signs the app out, so airplane mode is the easier way to test this. |
| Rename | Person icon → **Edit name**. The peer sees your next message under the new name. |
| Sign out of all devices | Sign in with the same account on a second emulator, then choose **Sign out of all devices** on one. The other drops to the sign-in screen at its next request or reconnect. Messages sent to its rooms no longer reach it as notifications. |
| Rate limit | Paste 25 lines into the peer quickly. Sends past 20 in 10 s are refused; in the app they show **Not sent**. |

### 6. Reset

- **Server data:** stop the server and delete `server/chat-relay/data/`. Accounts, rooms, messages and memberships live in `data/chat.db`. In the local mode, sessions live in memory, so restarting the server signs everyone out. With Redis configured they survive restarts.
- **App data:** `adb shell pm clear com.example.myapplication`. This also clears the other features' saved data and signs you out.

### Troubleshooting

| Symptom | Likely cause |
| --- | --- |
| Offline banner never goes away | The server isn't running, or the URL is wrong. Check <http://localhost:8080/healthz>. On a phone, `adb reverse` was not run (or the phone was reconnected since), or `local.properties` was changed without rebuilding. |
| `CLEARTEXT communication ... not permitted` in Logcat | A staging or release build, or a debug build reaching a plain-HTTP host that isn't in its URLs. Use a debug build with that host in `AUTH_API_BASE_URL`/`CHAT_RELAY_WS_URL`, or `https://`/`wss://`. |
| Build fails: "The debug build allows cleartext only to the local network" | A debug URL uses `http://` or `ws://` to a public host. Use `https://`/`wss://` for it, or the server's local address. |
| Banner: "Can't verify the chat server's certificate" | The server's key isn't one of the build's pins, or its certificate isn't trusted (staging: is `STAGING_CA_CERT` set, and the server started with `certs/server.crt`?). See [TLS and certificate pinning](auth.md#tls-and-certificate-pinning). |
| `EADDRINUSE` when starting the server | Port 8080 is taken. Create `server/chat-relay/.env` with `PORT=8081`; the `dev`, `start` and `peer` scripts read it. Then use `:8081` in `CHAT_RELAY_WS_URL` and in `adb reverse`. |
| `npm run dev` fails with `node:sqlite` errors | Node is older than 22.13. |
| Signed out right after the server restarts | Expected in the local mode: sessions are in memory. Sign in again, or run with Redis. |
| "Can't reach the server" on the sign-in screen | Same causes as the offline banner; check `AUTH_API_BASE_URL` too. |

## Using a deployed server

Deploy `server/chat-relay` (it has a Dockerfile; see its [README](../../server/chat-relay/README.md)) behind TLS. Then build the release with `RELEASE_API_BASE_URL`, `RELEASE_CHAT_RELAY_WS_URL=wss://your-host/ws` and `RELEASE_SERVER_PINS` (see [TLS and certificate pinning](auth.md#tls-and-certificate-pinning)).

## Push setup (optional)

Without push, the chat still works: the app catches up when it returns to the foreground. With push, members whose app is in the background get a notification.

- **FCM:**
  1. Create a Firebase project and add an Android app with the package `com.example.myapplication`.
  2. Set `FIREBASE_APPLICATION_ID`, `FIREBASE_API_KEY`, `FIREBASE_PROJECT_ID` and `FIREBASE_SENDER_ID` in `local.properties`. The app reads these instead of `google-services.json`.
  3. On the server, set `GOOGLE_APPLICATION_CREDENTIALS` in `server/chat-relay/.env` to the path of a service-account key (Firebase console → Project settings → Service accounts).
- **HMS** (Huawei phones, including mainland China):
  1. Create the app in AppGallery Connect and enable Push Kit.
  2. Add your signing certificate's SHA-256 fingerprint.
  3. Set `HMS_APP_ID` in `local.properties`, and `HMS_APP_ID` plus `HMS_CLIENT_SECRET` in the server's `.env`.

- **JPush** (Xiaomi, OPPO, vivo, Honor and Meizu phones in mainland China): see [Push in mainland China](#push-in-mainland-china-jpush).

Restart the server after editing `.env`.

## Push in mainland China (JPush)

Most Android phones sold in mainland China have no Google Play services, so FCM can't reach them. Huawei phones use HMS (above). Xiaomi, OPPO, vivo, Honor (since its split from Huawei) and Meizu each run their **own** push channel. On those phones, the brand's channel is the only reliable way to reach an app that has been closed. The app reaches them through **JPush** (Aurora Mobile, `cn.jiguang.sdk`), an aggregator: one SDK with vendor plugins, and one server API that routes each push through the right channel.

**How it works**
- `JPushPushProvider` (priority 2) is picked only when neither FCM nor HMS is usable. Nothing JPush-related starts before then, so on other phones the SDK stays idle.
- The vendor channels deliver only notifications while the app is closed. The server therefore sends a notification: the room name as its title, "sender: message" as its text, and the chat payload in its extras.
- Tapping the notification opens `MainActivity` on that room. The server sets an intent URI with the action `<applicationId>.action.OPEN_CHAT_ROOM`, which `MainActivity` declares, plus the room id extra.
- If the app is running when a notification arrives, `AppJPushReceiver` passes the extras on, marked `_notificationShown`. `ChatPushHandler` then stores the message without posting a second notification.
- If the app isn't running, nothing reaches the app. The message arrives with the catch-up sync when the app opens.
- The registration id (JPush's token) reaches the server like the other tokens: `PUT /v1/devices/{deviceId}` with `provider: "jpush"`.

**Setup**
1. Register the app at JPush (Aurora Mobile, which needs a mainland-China account) and copy its **AppKey** and **Master Secret**.
2. Register the app with each phone brand you want to reach. Each one needs a developer account, and Xiaomi, OPPO and vivo also require the app to be listed in their stores:

   | Brand | Console | Keys |
   | --- | --- | --- |
   | Xiaomi | Xiaomi Open Platform → Push | AppID, AppKey (and AppSecret for JPush) |
   | OPPO / OnePlus / realme | OPPO Open Platform → Push | AppID, AppKey, AppSecret (and Master Secret for JPush) |
   | vivo / iQOO | vivo Open Platform → Push | AppID, AppKey (and AppSecret for JPush) |
   | Honor | Honor Developer Services → Push | AppID (and the client id/secret for JPush) |
   | Meizu | Flyme Open Platform → Push | AppID, AppKey (and AppSecret for JPush) |

3. Enter each brand's server-side keys in the **JPush console** (vendor channel settings), so JPush can push through them.
4. In `local.properties`, set:
   - `JPUSH_APPKEY`;
   - the client-side vendor keys, exactly as the consoles show them (blank leaves that brand off): `XIAOMI_APPID`, `XIAOMI_APPKEY`, `OPPO_APPKEY`, `OPPO_APPID`, `OPPO_APPSECRET`, `VIVO_APPKEY`, `VIVO_APPID`, `HONOR_APPID`, `MEIZU_APPKEY`, `MEIZU_APPID`;
   - optionally `JPUSH_CHANNEL` (the default is `developer-default`).
5. On the server, set `JPUSH_APP_KEY` and `JPUSH_MASTER_SECRET` in `.env`, and `ANDROID_PACKAGE` if the applicationId changes.
6. **Message category:** chat counts as a private (IM) message.
   - vivo: the server already sends it with `classification: 1`.
   - Xiaomi and OPPO: apply for an IM or private-message channel in their consoles and set its id as `JPUSH_XIAOMI_CHANNEL_ID` / `JPUSH_OPPO_CHANNEL_ID`.

   Without this, those brands treat chat notifications as marketing, with low priority and small daily quotas.
7. Test on retail mainland-China phones. Global versions of these phones, or a VPN, don't exercise the vendor channels.

**Privacy and compliance.** Mainland-China app stores require that the push SDK isn't started before the user agrees to the privacy policy, and that it doesn't wake other apps.
- The app starts JPush only in `JPushPushProvider.fetchToken()`, never from its content provider, and turns off auto-wakeup (`JCollectionAuth.enableAutoWakeup(false)`).
- **Before a China release:** add a privacy-consent screen and call `PushManager.start()` only after the user agrees. Today the app calls it at launch.
- `core:push` removes the permissions the JPush SDK asks for but push doesn't need:
  - background location, phone state and Wi-Fi state;
  - `QUERY_ALL_PACKAGES`;
  - external storage.

**Other notes**
- **Process guard:** JPush runs part of itself in a `:pushcore` process, so `MyApplication` starts push and the chat socket only in the main process.
- **Robolectric:** JPush's classes ship without the stack-map frames the desktop JVM verifier needs. Unit tests in modules that merge `core:push` (`app`, `feature-chat`) run with `-XX:-BytecodeVerificationRemote` (`JPUSH_ROBOLECTRIC_JVM_ARGS` in `build-logic`).

## Without the server

When the user answers **No** to "Have you started the local server?" (or turns the server off in Settings), there is no account:

| Name prompt | Person menu |
| :---: | :---: |
| <img src="../screenshots/chat-name-required.png" width="200" alt="Dialog: Your name, with Leave chat and Save"> | <img src="../screenshots/chat-menu-local.png" width="200" alt="Chats list offline with the person menu showing only Edit your name"> |

The [no-server clip](../clips/no-server-mode.gif) shows the whole path.

- **Identity**: `ModeAwareChatProfileRepository` switches on the mode. Without the server it uses `LocalChatProfileRepository`: a random id made on first use and the name the user enters, in the app DataStore under the same keys as before accounts (`chat.userId`, `chat.displayName`). `ObserveChatAccountUseCase` tells the rooms screen whether a name is needed and whether sign out applies.
- **Socket**: the manager connects without signing in. `onConnected` sends `hello` with the local id and name, and `register_push` with the vendor token (again whenever it changes). This is protocol v1's anonymous path, which the relay accepts only with `AUTH_REQUIRED=false` (development only). Against a server that requires auth, the upgrade is refused with 401 and chat stays offline: messages are kept as failed and can be resent later, as when no server runs at all.
- **Push**: `DeviceRegistrar` registers nothing over REST; the token goes on the socket as above.

## Limits

- Rooms are public: anyone signed in who knows or searches a name can join. Only creating them is limited (see Room limits).

### Private rooms (future)

Not built yet. The plan, briefly:

- **Owner**: whoever creates the room; owners can remove members and pass ownership on.
- **Invites**: a link or short code is the only way in. Private rooms are left out of search.
- **Ids**: a private room's id would be generated rather than its name, so two private rooms can share a name. The server would check membership before `join` instead of creating the room.
- **App**: a "Private" switch when creating, an invite sheet, and an owner menu on members.
- JPush has been checked against its real servers only with a fake AppKey: the SDK starts, registers and gets "invalid AppKey" back. Delivery through each brand's channel still needs real keys and retail mainland-China phones.
- Notifications that the phone's own push service shows (JPush) are not cleared when the room is read in the app. Ones the app posts itself (FCM, HMS) are.

## Tests

- **Use cases (`feature-chat`)**: one test class per use case: mapping to UI models with a fixed clock, change propagation, `RoomNotFound`, typed errors passed through, the search rules (blank, joined marks, offline fallback), name validation (and the local name without the server), notification clearing.
- **Unit (`feature-chat`)**: protocol encode/decode; the repository against an in-memory Room DB and a fake socket (ack → sent, ack timeout → failed → resend, offline send kept as failed, dedupe, unread and mark-read, unjoined rooms dropped, ordering by activity, create taken/new, search merge and timeout, hello and sync (by `seq`, or by time before any `seq`) on connect, a `resync` lowering the watermark below the first missing seq and holding it until the room's sync is done, ordering by `seq`, acks storing `seq`, rate-limited sends and sends the server couldn't store failing at once, delete + leave, joins and leaves waiting for the server's answer (timeout, offline or refused → kept pending, a server older than v4 → done once sent without a `reqId`, waiting for the welcome on a new connection, pending rooms retried on reconnect, rooms updating while a request is on its way, a second join waiting for the first and sending nothing, left out of the hello for a pending join, kept in it for a pending leave, no notification while leaving, retry, rejoining a room being left, deleting a pending join locally), the background retry (queued only while a room is pending, on app start, and on a push for a room being left; REST join and leave settling the room or keeping it pending; a room settled meanwhile not sent; a hello waiting for a background call in flight; a background join while connected telling the connection), push storage, stale sending → failed); the local hello and push token without the server; `ChatConnectionManager` (connects in foreground, grace period, quick app switch keeps the socket, offline, backoff, only while signed in, without the server with nobody signed in and resending a new push token, never before a mode is chosen, sign-out disconnects at once, reconnect after a 4401 close); both ViewModels (account name, edit name and its failures, sign out and sign out everywhere, the required name and no sign out without the server, the notification permission asked once (decided and recorded together, so two screens opening at once ask once), create/taken/join, delete confirmation (busy until confirmed), a join shown busy that ignores a second tap, pending join and leave messages, tapping a pending room retries and opens it, retry of a pending leave, resend failures shown, debounced and offline search, mark-read only while visible, process-death restore, the rooms screen starting its observers on first collect and only once).
- **Background retry (`PendingRoomsWorker`, `ChatMembershipRemote`, the scheduler)**: every pending room finished; no call when signed out or without the server, and none after the session ends mid-run; retry while unreachable and giving up after 5 attempts; a 401 stopping only when the session ended; a 404 leaving it to the socket; a refused room not stopping the others; rooms pending meanwhile picked up once; the REST paths, methods, body and escaping (MockWebServer) and each status's outcome; one unique job that waits for a network, cancelled on sign out.
- **Compose (Robolectric)**: bubbles on the right/left, resend only on failed messages, room tap/long-press/delete menu/confirm, pending rows with Retry, busy rows ignoring taps, offline banner, FAB badge (shown, capped at 99+, hidden).
- **`core:push`**: provider selection (FCM, then HMS, then JPush, then none), dispatch to handlers, and JPush extras parsing (numbers to strings, nested values dropped, malformed extras ignored, the "already shown" marker). `ChatPushHandler` (in `feature-chat`) stores pushes and notifies, except when the channel already showed the notification, or for duplicates and your own messages.
- **Names**: `RoomNamesTest` runs the shared `names.json` table (the server's `phase2.test.ts` runs the same one).
- **Deleted accounts and room limits**: the repository labels a deleted sender's stored messages from `user_deleted`, from `sync_done.deletedSenders` and from a message flagged `senderDeleted`, and maps the room-limit errors.
- **Notification deep links (`app`)**: `AppShellViewModelTest` (JVM) checks how a tapped notification's room id becomes back-stack steps from each starting screen, and that a room id that isn't on the device opens nothing. `ChatDeepLinkTest` (instrumented) sends real intents to `MainActivity`, both at launch and through `onNewIntent`, and an intent with someone else's room id.
- **Instrumented (`app`)**: `MyAppDatabaseMigrationTest` migrates 2 → 3 (liked restaurants kept, chat tables added), 3 → 4 (`seq` added, anonymous chat rows cleared), up to 6 → 7 (`senderDeleted`, messages kept unlabelled) and validates each schema. Tests of the signed-in app sign a test account in first with `SignedInRule`.
- **Server**: `npm test` (vitest) covers accounts and tokens, Phase 2 (`phase2.test.ts`: every route refusing a signed-out session's token, the per-account wrong-password limit, the shared names table, the room creation and membership limits on each path, password change and account deletion, deleted-sender labels in sync and history) (register, login, refresh rotation and reuse detection, logout and logout-all, REST rate limits), pushes only to devices that are still signed in (`security.test.ts`: logout-all, reuse revocation, expired sessions, no re-registration after sign out), `TRUST_PROXY` (a faked `X-Forwarded-For` can't dodge the login limit; `X-Forwarded-Proto` is believed only from the proxy), the WebSocket upgrade auth and 4401 expiry, sessions (also against Redis when `REDIS_URL` is set), `seq` assignment and reseeding, relay/ack/push routing to every device, invalid tokens, duplicate sends, sync cursors, create/search, membership replacement, validation and rate limiting, plus `JPushSender`: request body and auth, the open-room intent, the payload size cap, the optional Xiaomi/OPPO channel ids, and code 1011 marking a registration id as invalid while other errors don't.
