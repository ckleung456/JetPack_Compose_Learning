# My Application

A native Android app built with Jetpack Compose, showcasing a multi-module architecture with four independent features:

- a **Country browser**;
- a **DoorDash-style restaurant list**;
- a **Yelp-backed "Pizza & Beer" business search**, with device-location support and likes;
- a **TikTok-style vertical video feed** built on ExoPlayer (Media3), with paging, preloading and two switchable playback engines.

Around them:

- **Chat.** An app-wide chat (a floating button with an unread badge) lets people create, search for and join rooms by name and message each other in real time. Push arrives while the app is in the background: FCM, Huawei HMS, and JPush for Xiaomi, OPPO, vivo, Honor and Meizu phones in mainland China.
- **Relay server and sign in.** Chat runs on a small relay server in `server/chat-relay`. The server also provides **accounts**: sign in and registration, encrypted tokens with silent refresh, and fingerprint sign-in. With Redis it runs as **several instances** behind a load balancer: Redis pub/sub carries each message to the sockets on the other instances, and a durable Redis stream queues the pushes. Debug builds ask on first launch whether that server is running; without it, the app works with no sign in and chat stays on the device. Staging and release builds reach the server only over TLS and **pin its public key**; debug builds allow plain HTTP to a server on the local network only.
- **Assistant.** An app-wide in-app assistant (a second floating button) understands free-form requests such as "help me look for business starting with ab" and drives every feature. The same functions are exposed to system agents through Jetpack **AppFunctions**.
- **Settings.** A settings screen, opened from the gear in every top bar, collects the server, account and video options.

It's structured as a playground for modern Android patterns: Navigation 3, Hilt, Room, DataStore, Paging 3, Media3, Retrofit/Flow, OkHttp WebSockets with certificate pinning, WorkManager, FCM/HMS push, AndroidX Biometric, Play Services location, and a layered set of shared core modules.

| Without the server | With the server |
| :---: | :---: |
| <img src="docs/clips/no-server-mode.gif" width="280" alt="Clip: answer No to the server question, the Countries tab opens, the chat asks for a name and shows offline, and Settings shows the server switch off"> | <img src="docs/clips/server-mode.gif" width="280" alt="Clip: answer Yes, create an account, enable fingerprint sign-in, the tabs open, the gear opens Settings with the signed-in account, and Change password opens"> |
| No sign in; chat stays on the device | Create an account, enable fingerprint sign-in, manage the account in Settings |

More screens are in the [screenshots gallery](docs/screenshots.md).

## Documentation

| Topic | Where |
| --- | --- |
| Screenshots of every feature | [docs/screenshots.md](docs/screenshots.md) |
| Features in depth | [Country](docs/features/country.md) · [DoorDash](docs/features/doordash.md) · [Business](docs/features/business.md) · [Videos](docs/features/videos.md) · [Assistant](docs/features/assistant.md) · [Chat](docs/features/chat.md) · [Auth](docs/features/auth.md) · [Settings](docs/features/settings.md) |
| Patterns, module dependency rules, Gradle convention plugins, core modules | [docs/architecture.md](docs/architecture.md) |
| API keys, endpoints and permissions | [docs/configuration.md](docs/configuration.md) |
| Requirements and library versions | [docs/tech-stack.md](docs/tech-stack.md) |
| Running the tests, test approach and coverage | [docs/testing.md](docs/testing.md) |
| The relay server: API, tokens, rate limits, Postgres and Redis, running several instances | [server/chat-relay/README.md](server/chat-relay/README.md) |
| Refreshing the screenshots and clips | [docs/screenshots/README.md](docs/screenshots/README.md) |

## Modules

```
MyApplication/
├── build-logic/             # Included build with the Gradle convention plugins and module dependency rules
├── app/                     # Application shell: DI wiring, Room DB, top-level navigation, theme, app gate, app shell ↔ assistant bridge, server and network security config per build type
├── core/
│   ├── domain/              # Pure contracts: Result/EmptyResult, DataError/Kind, UseCaseOutputWithStatus, LocationAddressProvider, assistant contracts
│   ├── network/             # Retrofit FlowErrorHandlingCallAdapterFactory + typed RetrofitException, NetworkMonitor (connectivity)
│   ├── presentation/        # Compose components, UIState, error mapping, location permission requester, Navigation 3 plumbing, settings section contract, biometric prompt
│   ├── push/                # Push channels: FCM, HMS Push Kit or JPush (Chinese phone brands) picked per device, PushMessageHandler multibinding
│   ├── auth/                # Server mode, server config with certificate pins, session: encrypted token store, in-memory tokens, refresh (interceptor + authenticator), fingerprint credential store, sign-out hooks
│   ├── shared-lib/          # FlowUseCase, ObserveAsEvents, location permission helpers, utilities, AssistantCommandBus, text matching, SharedPreferences/DataStore providers
│   └── location/            # FusedLocationAddressProvider (Play Services + Geocoder) and its Hilt LocationModule
└── features/
    ├── feature-country/     # Browse countries fetched from a REST API, search, and view details
    ├── feature-doordash/    # Browse nearby restaurants, like/unlike them (persisted locally)
    ├── feature-business/    # Search nearby pizza & beer spots on Yelp, filter/search, like, view details
    ├── feature-video/       # TikTok-style vertical video feed: ExoPlayer, paging, preloading, autoplay and engine settings
    ├── feature-chat/        # Chat rooms over a WebSocket: create/search/join, unread badge, resend, push notifications
    ├── feature-chat-api/    # Chat contract: ChatRoute, ChatDeepLink (notification → room), JoinedChatRooms
    ├── feature-auth/        # Server question, sign in / register, fingerprint sign-in, Server & account settings, device registration
    ├── feature-auth-api/    # Auth contract: AuthRoute (Login, Register), typed AuthRequest (set server mode)
    ├── feature-settings/    # Settings screen: the sections features contribute (Server & account, Videos)
    ├── feature-settings-api/# Settings contract: SettingsRoute
    ├── feature-assistant/   # In-app assistant: on-device NLU, command executor, floating chat UI, AppFunction service
    ├── feature-country-api/ # Countries contract: CountryRoute, typed CountryRequest, CountryQueries + CountrySummary
    ├── feature-doordash-api/# DoorDash contract: DoordashRoute, typed DoordashRequest, RestaurantQueries + RestaurantSummary
    ├── feature-business-api/# Business contract: BusinessRoute, typed BusinessRequest, BusinessQueries + BusinessSummary
    └── feature-video-api/   # Video contract: VideoRoute, typed VideoRequest (open feed, set autoplay), VideoAutoplayChoice
server/
└── chat-relay/              # Node/TypeScript server: accounts and tokens, chat WebSocket, Postgres or SQLite, Redis or memory, several instances over Redis pub/sub, FCM/HMS/JPush push
```

Features never depend on each other: they share contracts through their `-api` modules, and the build enforces the module rules. Every use case is a `FlowUseCase`, and ViewModels handle each of its outputs (progress, success, failure); plain checks are util functions rather than use cases. See [docs/architecture.md](docs/architecture.md) for the patterns, the rules, the Gradle setup and the core modules.

## Features

| Feature | What it does | Details |
| --- | --- | --- |
| Country | Countries from a REST API in A–Z sections, live search by name, code or capital, and a detail screen | [docs/features/country.md](docs/features/country.md) |
| DoorDash | Nearby restaurants with likes saved in Room, and a detail screen | [docs/features/doordash.md](docs/features/doordash.md) |
| Business | Yelp pizza and beer places near an address or the device location, with filters, search, likes (DataStore) kept in sync between list and detail | [docs/features/business.md](docs/features/business.md) |
| Videos | TikTok-style vertical feed on ExoPlayer: paging with a load-more page, preloading with two switchable engines (Media3 PreloadManager or a 3-player pool), shared disk cache, saved autoplay setting, fullscreen in landscape | [docs/features/videos.md](docs/features/videos.md) |
| Auth | Debug builds ask on first launch whether the local server runs; without it the app works with no sign in. Staging and release always use the server, and the sign-in screens show a connection banner with Retry when it can't be reached. With it: email + password sign in and registration (the display name is the chat name), fingerprint sign-in when the session ends, tokens encrypted at rest and kept in memory with silent refresh, sign out and sign out of all devices, change password (other devices signed out, fingerprint sign-in kept after one prompt) and delete account, and a per-account limit on wrong passwords | [docs/features/auth.md](docs/features/auth.md) |
| Chat | Rooms by name with search and "name taken, join?", real-time messages with unread badges, resend for failed messages, joins and leaves made offline kept pending and retried (on reconnect, and in the background with WorkManager), and FCM/HMS/JPush push while in the background (with a small relay server). Names may use emoji (invisible characters are removed), rooms are public with limits on creating them, a deleted account's messages show "Deleted user", and a notification only opens a room that's on the device | [docs/features/chat.md](docs/features/chat.md) |
| Settings | Opened from the gear in every top bar: Server & account (server mode, fingerprint sign-in, sign out, change password, delete account) and Videos (autoplay, playback engine), each section contributed by its feature | [docs/features/settings.md](docs/features/settings.md) |
| Assistant | On-device chat that understands free-form requests and drives every feature; the same functions are exposed to system agents as AppFunctions | [docs/features/assistant.md](docs/features/assistant.md) |

## Build & run

Requirements: Android Studio with AGP 9.4 support, JDK 17+, Android SDK 37, and Node.js 22.13+ for the relay server ([details](docs/tech-stack.md)). Put the API endpoints and the Yelp key in a git-ignored `secrets.properties` or `local.properties` ([configuration](docs/configuration.md)). The Yelp key goes into debug builds only; a release build gets it from the server.

```
./gradlew :app:assembleDebug
```

Or open the project in Android Studio and run the `app` configuration.

### Build types

| Build type | Server | Network |
| --- | --- | --- |
| `debug` | `AUTH_API_BASE_URL`, `CHAT_RELAY_WS_URL` (default: the local server at `10.0.2.2:8080`) | Plain HTTP allowed only to local addresses (emulator host, loopback, private IPs, `.local`/`.lan` names); a public `http://` host fails the build |
| `staging` | `STAGING_*` (default: `https://10.0.2.2:8443/`) | Debuggable, but like release on the network: TLS only, pinned keys; can trust a local test CA |
| `release` | `RELEASE_API_BASE_URL`, `RELEASE_CHAT_RELAY_WS_URL`, `RELEASE_SERVER_PINS` (no defaults) | TLS only, pinned keys. Won't package without https/wss URLs and at least two pins (the live key and a spare) |

The settings come from `-P` Gradle properties (e.g. CI secrets), `local.properties`, or `local.defaults.properties`. See [TLS and certificate pinning](docs/features/auth.md#tls-and-certificate-pinning) for the pins, rotating keys, and trying staging against a local TLS server.

### Running the server locally

In debug builds, on first launch the app asks whether you have started the local server (staging and release always use the server and don't ask). Answer **No** to use the app without it (no sign in; chat stays on the device). For accounts and chat with others, start the server first and answer **Yes**. On the emulator no configuration is needed:

1. Start the server and keep this terminal open:
   ```
   cd server/chat-relay
   npm install
   npm run dev
   ```
   Wait for `chat-relay listening on :8080`. With nothing configured it runs on local stand-ins (SQLite, in-memory sessions, mock tokens); see [the server README](server/chat-relay/README.md) for Postgres and Redis.
2. Run the app on an emulator, answer **Yes** to the server question, tap **Create account**, and register with any email. You can change the answer later in Settings (the gear in any top bar). Then tap the upper floating button for the chat.
3. Optional: in a second terminal, add another chat user to talk to:
   ```
   cd server/chat-relay
   npm run peer -- --room "Test" --name Alex
   ```

**Chat without accounts.** If you answered **No**, chat still works with the server when it runs in the old anonymous mode, where each install is identified by its own id and the name you enter:

```
cd server/chat-relay
AUTH_REQUIRED=false npm run dev        # PowerShell: $env:AUTH_REQUIRED='false'; npm run dev
npm run peer -- --anonymous --room "Test" --name Alex   # optional second user, in another terminal
```

The log then shows `auth=anonymous`. This mode works with the SQLite store only, and the server refuses it in production. With the default `AUTH_REQUIRED=true`, an app that answered **No** stays offline in chat. See [Chat without the server](docs/features/chat.md#without-the-server).

For a phone on USB or the same Wi-Fi, troubleshooting, things to try and resetting, see [Testing locally with the relay server](docs/features/chat.md#testing-locally-with-the-relay-server).

**Several server instances.** With Postgres and Redis, two relay instances can run behind nginx (round robin, no sticky sessions) with Docker:

```
cd server/chat-relay
JWT_SECRET=$(openssl rand -base64 48) docker compose --profile cluster up --build   # the app's debug build talks to :8080 as before
```

Each instance holds its own sockets. Redis keeps presence (which instance holds whose sockets) and carries each message once per other instance holding a member; sign out, rename and account deletion reach every instance. A message lost between instances is always stored first: the instances notice the gap and tell the affected apps which rooms to sync again (the `resync` frame, protocol v5). Needs one Redis node (6.2+) or Sentinel, not Redis Cluster. Details: [server README, Several instances](server/chat-relay/README.md#several-instances).

## Testing

```
./gradlew testDebugUnitTest :build-logic:convention:test   # JVM unit and UI tests, module rules
./gradlew :app:connectedDebugAndroidTest                   # instrumented tests on a device
cd server/chat-relay && npm test                           # relay server
REDIS_URL=redis://localhost:6379 npm test                  # also the Redis tests (sessions, presence, pub/sub, push stream)
```

All the test kinds, reports and how the tests are written: [docs/testing.md](docs/testing.md).
