# Chat (rooms, real-time messages, background push)

[← Back to README](../../README.md)

A second floating button, above the assistant's, opens the chat. Users pick a display name, then create, search for and join rooms by name, and chat with anyone else in the room on another device. The button shows the number of unread messages across all rooms; the badge goes away once everything is read.

**To try it on your computer**, see [Testing locally with the relay server](#testing-locally-with-the-relay-server). It takes three commands and needs no accounts.

| What | How it behaves |
| --- | --- |
| Your name | Asked for the first time the chat opens; change it with the person icon. Others see it next to your messages. Each install also gets a random user id that marks "your" messages. |
| Room list | Joined rooms, most recently active first, with the last message, its time and an unread badge. Long-press a room → **Delete** → confirm. Deleting leaves the room and removes it and its messages from this device only. |
| New room | The name is the room's id ("Hiking Club", " hiking  club" and "HIKING CLUB" are the same room). If the name is taken, you're asked whether to join that room instead. |
| Search | Searches room names on the server as you type (joined rooms are marked **Open**, others **Join**). Offline, it shows matching rooms you've joined. |
| Room | Your messages on the right, everyone else's on the left with the sender's name at the start of a run (the bubble is the shared `ChatBubble` from `core:presentation`, also used by the assistant). Opening a room marks it read and clears its notification. |
| Failed messages | A message that can't be sent (offline, or no server ack within 10 s) stays in the room marked **Not sent** with a resend button. Messages still sending when the app was killed are marked failed on the next start. |
| Background | About 5 s after the app leaves the foreground, the socket closes. New messages then arrive as a push and show a notification that opens that room. The push comes from FCM, from HMS on Huawei phones without Google Play services, or from JPush on Xiaomi, OPPO, vivo, Honor and Meizu phones in mainland China. FCM and HMS pushes are also stored, so the badge is already right. When the app comes back it reconnects and catches up on anything it missed. |

## Why there is a relay server

The original plan used the free websocket.in relay, but it rejected the provided API key ("Unkown API Key"), and a pure broadcast relay can't do what the feature needs anyway: it has no rooms, no history, no unread counts and can't trigger push. `server/chat-relay` replaces it with a small Node service that hosts the WebSocket, stores rooms/members/recent messages in SQLite, answers search and "name taken" authoritatively, and sends FCM/HMS pushes to members who have no open connection. See [server/chat-relay/README.md](../../server/chat-relay/README.md).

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
- **Protocol**: JSON frames with a `type` (`hello`, `join`, `leave`, `send`/`ack`, `msg`, `search`, `create`, `sync`, `register_push`). Defined in `ChatFrames.kt` and `server/chat-relay/src/protocol.ts`. Unknown types and fields are ignored by both sides.
- **Delivery**: a sent message is stored locally as `SENDING` with a client-made id, becomes `SENT` with the server's time on `ack`, and `FAILED` otherwise. The same id dedupes a message arriving via socket, sync and push. Server times are strictly increasing, so each room's newest one is its sync cursor.
- **Notification taps**: `MainActivity` reads the room id extra (`ChatDeepLink.EXTRA_ROOM_ID`) from the launch intent and from `onNewIntent`, and hands it to `AppShellViewModel`. The view model turns it into back-stack steps, based on the screen the shell last reported:
  - from a tab screen, the room list and then the room, so Back leads to the list;
  - from the room list, just the room;
  - from another room, that room is replaced;
  - from the same room, nothing.

  `AppFeatureNavigation` runs the steps. A room that isn't on the device closes itself with "room not found".
- **Membership**: every connection starts with `hello` carrying the full list of joined rooms, which replaces the server's list, so a room deleted while offline stops getting messages and pushes.
- **Storage**: entities and the DAO live in `feature-chat`; the app's `MyAppDatabase` (version 3) includes them with a written `MIGRATION_2_3`, so liked restaurants survive the upgrade.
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

Wait until it prints `chat-relay listening on :8080 (ws path /ws)`. It also prints `Push: disabled` when no push credentials are set; that is expected. To check that the server is up, open <http://localhost:8080/healthz> in a browser. It should answer `ok`. Leave this terminal open.

### 2. Point the app at the server

| Running the app on | What to do |
| --- | --- |
| **Android emulator** | Nothing. The default `CHAT_RELAY_WS_URL=ws://10.0.2.2:8080/ws` (in `local.defaults.properties`) already reaches your computer. `10.0.2.2` is the emulator's address for the host machine. |
| **Phone over USB** | Run `adb reverse tcp:8080 tcp:8080`, so the phone's `localhost:8080` reaches your computer. Then add `CHAT_RELAY_WS_URL=ws://localhost:8080/ws` to `local.properties` and rebuild. Run `adb reverse` again each time you reconnect the phone. |

Debug builds may use plain `ws://` only for `10.0.2.2`, `localhost` and `127.0.0.1` (`app/src/debug/res/xml/network_security_config.xml`). Release builds need `wss://`. After you change `local.properties`, rebuild the app: the URL is compiled into `BuildConfig`.

### 3. Run the app and open the chat

1. Install and start the debug build: run `./gradlew :app:installDebug`, or use the `app` run configuration in Android Studio.
2. Tap the **upper** floating button at the bottom right; the lower one is the assistant.
3. Enter your name when asked.
4. Tap **New room** and create a room, for example `Test`.

If the screen shows the offline banner, the app can't reach the server. See [Troubleshooting](#troubleshooting).

### 4. Add a second user

Chatting needs someone else in the room. You can either start a terminal user or use a second device.

**A terminal user** is the easiest. Open a second terminal:

```sh
cd server/chat-relay
npm run peer -- --room "Test" --name Alex
```

It joins the room, which it creates if needed, and prints the room's recent messages and every new one. Each line you type is sent as Alex. Press Ctrl+C to quit. Options:
- `--room`: the room name; it is matched the same way as in the app, ignoring case and extra spaces.
- `--name`: the sender name. The same name is the same user each time.
- `--url`: the server address; the default is `ws://localhost:8080/ws`.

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

### 6. Reset

- **Server data:** stop the server and delete `server/chat-relay/data/`. Rooms, messages and memberships live in `data/chat.db`.
- **App data:** `adb shell pm clear com.example.myapplication`. This also clears the other features' saved data. The chat then asks for a name again and the device becomes a new user.

### Troubleshooting

| Symptom | Likely cause |
| --- | --- |
| Offline banner never goes away | The server isn't running, or the URL is wrong. Check <http://localhost:8080/healthz>. On a phone, `adb reverse` was not run (or the phone was reconnected since), or `local.properties` was changed without rebuilding. |
| `CLEARTEXT communication ... not permitted` in Logcat | A release build, or a host other than `10.0.2.2`/`localhost` over `ws://`. Use a debug build, or `wss://`. |
| `EADDRINUSE` when starting the server | Port 8080 is taken. Create `server/chat-relay/.env` with `PORT=8081`; the `dev`, `start` and `peer` scripts read it. Then use `:8081` in `CHAT_RELAY_WS_URL` and in `adb reverse`. |
| `npm run dev` fails with `node:sqlite` errors | Node is older than 22.13. |

## Using a deployed server

Deploy `server/chat-relay` (it has a Dockerfile; see its [README](../../server/chat-relay/README.md)) behind TLS. Then set `CHAT_RELAY_WS_URL=wss://your-host/ws` in `local.properties` and rebuild.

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
- The registration id (JPush's token) reaches the server through the usual `register_push` frame, with `provider: "jpush"`.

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

## Limits

- Rooms are public: anyone who knows or searches a name can join. There is no authentication; the server trusts the user id the app sends. Add auth before exposing it beyond a trusted group.
- JPush has been checked against its real servers only with a fake AppKey: the SDK starts, registers and gets "invalid AppKey" back. Delivery through each brand's channel still needs real keys and retail mainland-China phones.
- Notifications that the phone's own push service shows (JPush) are not cleared when the room is read in the app. Ones the app posts itself (FCM, HMS) are.
- One device per user id (each install is its own user).

## Tests

- **Use cases (`feature-chat`)**: one test class per use case: mapping to UI models with a fixed clock, change propagation, `RoomNotFound`, typed errors passed through, the search rules (blank, joined marks, offline fallback), name validation, notification clearing.
- **Unit (`feature-chat`)**: protocol encode/decode; the repository against an in-memory Room DB and a fake socket (ack → sent, ack timeout → failed → resend, offline send kept as failed, dedupe, unread and mark-read, unjoined rooms dropped, ordering by activity, create taken/new, search merge and timeout, hello/register/sync on connect, delete + leave, push storage, stale sending → failed); `ChatConnectionManager` (connects in foreground, grace period, quick app switch keeps the socket, offline, backoff, token re-registration); both ViewModels (name prompt, create/taken/join, delete confirmation, debounced and offline search, mark-read only while visible, process-death restore).
- **Compose (Robolectric)**: bubbles on the right/left, resend only on failed messages, room tap/long-press/delete menu/confirm, offline banner, FAB badge (shown, capped at 99+, hidden).
- **`core:push`**: provider selection (FCM, then HMS, then JPush, then none), dispatch to handlers, and JPush extras parsing (numbers to strings, nested values dropped, malformed extras ignored, the "already shown" marker). `ChatPushHandler` (in `feature-chat`) stores pushes and notifies, except when the channel already showed the notification, or for duplicates and your own messages.
- **Notification deep links (`app`)**: `AppShellViewModelTest` (JVM) checks how a tapped notification's room id becomes back-stack steps from each starting screen. `ChatDeepLinkTest` (instrumented) sends real intents to `MainActivity`, both at launch and through `onNewIntent`.
- **Instrumented (`app`)**: `MyAppDatabaseMigrationTest` migrates a version 2 database with a liked restaurant to version 3 and validates the schema.
- **Server**: `npm test` (vitest) covers relay/ack/push routing, invalid tokens, duplicate sends, sync cursors, create/search, membership replacement, validation and rate limiting, plus `JPushSender`: request body and auth, the open-room intent, the payload size cap, the optional Xiaomi/OPPO channel ids, and code 1011 marking a registration id as invalid while other errors don't.
