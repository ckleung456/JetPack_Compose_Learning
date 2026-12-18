# My Application

A native Android app built with Jetpack Compose, showcasing a multi-module architecture with four independent features: a **Country browser**, a **DoorDash-style restaurant list**, a **Yelp-backed "Pizza & Beer" business search** with device-location support and likes, and a **TikTok-style vertical video feed** built on ExoPlayer (Media3) with paging, preloading and two switchable playback engines. An app-wide **chat** (a floating button with an unread badge) lets people create, search for and join rooms by name and message each other in real time, with push while the app is in the background: FCM, Huawei HMS, and JPush for Xiaomi, OPPO, vivo, Honor and Meizu phones in mainland China. It runs on a small WebSocket relay server in `server/chat-relay`. An app-wide **in-app assistant** (a second floating button) understands free-form requests such as "help me look for business starting with ab" and drives every feature. The same functions are exposed to system agents through Jetpack **AppFunctions**. It's structured as a playground for modern Android patterns — Navigation 3, Hilt, Room, DataStore, Paging 3, Media3, Retrofit/Flow, OkHttp WebSockets, FCM/HMS push, Play Services location, and a layered set of shared core modules.

## Documentation

| Topic | Where |
| --- | --- |
| Features in depth | [Country](docs/features/country.md) · [DoorDash](docs/features/doordash.md) · [Business](docs/features/business.md) · [Videos](docs/features/videos.md) · [Assistant](docs/features/assistant.md) · [Chat](docs/features/chat.md) |
| Module dependency rules, Gradle convention plugins, core modules | [docs/architecture.md](docs/architecture.md) |
| Test approach and coverage | [docs/testing.md](docs/testing.md) |
| Refreshing the screenshots | [docs/screenshots/README.md](docs/screenshots/README.md) |

## Screenshots

Captured from the debug build on a Pixel 10 Pro emulator (Android 17, 1280×2856, dark theme) using live API data (the video feed uses public sample clips). Two buttons float at the bottom right of every screen: the chat-rooms button and, below it, the assistant's. The chat-rooms button isn't in the screenshots taken before the chat feature existed.

### Countries

| Country list | Search | Country detail |
| :---: | :---: | :---: |
| <img src="docs/screenshots/countries.png" width="240" alt="Alphabetical list of countries with letter headers"> | <img src="docs/screenshots/countries-search.png" width="240" alt="Searching countries for 'can'"> | <img src="docs/screenshots/country-detail.png" width="240" alt="Canada detail with flag, capital, language and currency"> |
| A–Z sections; tap the search icon to filter | Matches name, code or capital (debounced) | Flag emoji, code, capital, region, language, currency |

### Business (Yelp "Pizza & Beer")

| Pizza & beer list | Beer filter | Change location | Business detail |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/business.png" width="200" alt="Nearby pizza places with photos, ratings, price, distance and a heart button; three places are liked"> | <img src="docs/screenshots/business-filter-beer.png" width="200" alt="List filtered to beer places with one liked"> | <img src="docs/screenshots/business-address-dialog.png" width="200" alt="Dialog to enter an address or use the current location"> | <img src="docs/screenshots/business-detail.png" width="200" alt="Business detail with a filled heart in the top bar, photo, rating, categories and weekly hours"> |
| Sections by category, search by name, All/Pizza/Beer chips, heart to like | Category filter; likes are kept across filters | Type an address or use device location | Like from the top bar; the list shows the same status when you go back |

### DoorDash

| Restaurant list |
| :---: |
| <img src="docs/screenshots/doordash.png" width="240" alt="DoorDash tab showing the error view with a Try Again button"> |
| The configured `DOORDASH_SERVER_ENDPOINT` currently returns **HTTP 404**, so this shows the shared error view with **Try Again**. The list and detail screens render once the endpoint responds. |

### Videos (TikTok-style feed)

| Feed | Settings | End of the feed |
| :---: | :---: | :---: |
| <img src="docs/screenshots/videos.png" width="240" alt="A portrait clip playing full screen with the engine chip, autoplay toggle and settings button on top and the title at the bottom"> | <img src="docs/screenshots/videos-settings.png" width="240" alt="Video settings bottom sheet with an autoplay switch and a choice between the Media3 PreloadManager and the player pool"> | <img src="docs/screenshots/videos-end.png" width="240" alt="The page after the last video saying you are all caught up"> |
| Swipe up and down; the next videos are already buffered. Tap to pause. The chip shows the active engine | Autoplay (also on the toolbar chip) and the playback engine, both saved | A page after the last loaded video shows *Loading more videos…*, *Retry*, or the end of the feed |

| Rotate to fullscreen |
| :---: |
| <img src="docs/screenshots/videos-fullscreen.png" width="600" alt="Landscape: the current video fills the screen with the system bars, bottom tabs and chat button hidden"> |
| Landscape plays the current video fullscreen: system bars, bottom tabs, the chat button and the overlays are hidden, and swiping is off. Playback continues without rebuffering |

### Chat

Captured against the local relay server (`server/chat-relay`), with the other people played by scripted users. See [Testing locally with the relay server](docs/features/chat.md#testing-locally-with-the-relay-server).

| Unread badge | Rooms | Room | Search |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/chat-fab.png" width="200" alt="Countries tab with the chat button above the assistant's showing a badge of 6 unread messages"> | <img src="docs/screenshots/chat-rooms.png" width="200" alt="Chats list: Weekend Football, Android Devs and Book Club with unread badges 3, 2 and 1, then Hiking Club, and a New room button"> | <img src="docs/screenshots/chat-room.png" width="200" alt="Hiking Club conversation: Alex's and Priya's messages on the left with their names, the user's own on the right"> | <img src="docs/screenshots/chat-search.png" width="200" alt="Searching rooms for 'club': Hiking Club marked Open and Book Club marked Join"> |
| The chat button counts unread messages across all rooms; the badge goes once everything is read | Most recent activity first, with the last message and an unread count per room | Your messages on the right, others' on the left with the sender's name | Searches room names on the server as you type; joined rooms say **Open** |

| Name already taken | Not sent → resend | Delete a room |
| :---: | :---: | :---: |
| <img src="docs/screenshots/chat-room-exists.png" width="200" alt="Dialog: A room named Photo Walks already exists. Do you want to join it?"> | <img src="docs/screenshots/chat-resend.png" width="200" alt="Offline banner and a message marked Not sent with a resend button beside the bubble"> | <img src="docs/screenshots/chat-delete.png" width="200" alt="Confirmation dialog: Delete Android Devs? The room and its messages are removed from this device and you leave the room"> |
| Creating a room whose name is used offers to join it instead | A message that can't be sent stays marked with a resend button | Long-press a room → **Delete**, then confirm |

### Assistant

| Chat | Search from another tab | Find at an address |
| :---: | :---: | :---: |
| <img src="docs/screenshots/assistant-chat.png" width="240" alt="Assistant chat box open over the Countries list with a greeting and suggestion chips"> | <img src="docs/screenshots/assistant-search.png" width="240" alt="Asked 'help me look for business starting with ab' on Countries; Business opened with 'ab' in its search field"> | <img src="docs/screenshots/assistant-find.png" width="240" alt="Asked 'find business of pizza at location 500 Howard Street'; Business moved to that address and the reply lists the pizza places"> |
| Tap the chat button; starter chips suggest what to ask | Opens the right tab and runs the action there | Moves Business to the address, applies the category and name text, and replies with the matches |

| With the keyboard | Open videos without autoplay |
| :---: | :---: |
| <img src="docs/screenshots/assistant-keyboard.png" width="240" alt="Chat box with the keyboard open; its top stays in place and the input sits just above the keyboard"> | <img src="docs/screenshots/assistant-videos.png" width="240" alt="Asked 'open videos without autoplay' on Countries; Videos opened with the autoplay chip off and the reply 'Opened videos with autoplay off.'"> |
| The box keeps its top edge; only its bottom follows the keyboard | Switches to Videos, saves autoplay off (the chip turns off) and replies |

To refresh them, see [docs/screenshots/README.md](docs/screenshots/README.md).

## Modules

```
MyApplication/
├── build-logic/             # Included build with the Gradle convention plugins and module dependency rules
├── app/                     # Application shell: DI wiring, Room DB, top-level navigation, theme, app shell ↔ assistant bridge
├── core/
│   ├── domain/              # Pure contracts: Result/EmptyResult, DataError/Kind, UseCaseOutputWithStatus, LocationAddressProvider, assistant contracts
│   ├── network/             # Retrofit FlowErrorHandlingCallAdapterFactory + typed RetrofitException, NetworkMonitor (connectivity)
│   ├── presentation/        # Compose components, UIState, error mapping, location permission requester, Navigation 3 plumbing, immersive/fullscreen effects
│   ├── push/                # Push channels: FCM, HMS Push Kit or JPush (Chinese phone brands) picked per device, PushMessageHandler multibinding
│   ├── shared-lib/          # FlowUseCase, ObserveAsEvents, location permission helpers, utilities, AssistantCommandBus, text matching, SharedPreferences/DataStore providers
│   └── location/            # FusedLocationAddressProvider (Play Services + Geocoder) and its Hilt LocationModule
└── features/
    ├── feature-country/     # Browse countries fetched from a REST API, search, and view details
    ├── feature-doordash/    # Browse nearby restaurants, like/unlike them (persisted locally)
    ├── feature-business/    # Search nearby pizza & beer spots on Yelp, filter/search, like, view details
    ├── feature-video/       # TikTok-style vertical video feed: ExoPlayer, paging, preloading, autoplay and engine settings
    ├── feature-chat/        # Chat rooms over a WebSocket: create/search/join, unread badge, resend, push notifications
    ├── feature-chat-api/    # Chat contract: ChatRoute, ChatDeepLink (notification → room)
    ├── feature-assistant/   # In-app assistant: on-device NLU, command executor, floating chat UI, AppFunction service
    ├── feature-country-api/ # Countries contract: CountryRoute, typed CountryRequest, CountryQueries + CountrySummary
    ├── feature-doordash-api/# DoorDash contract: DoordashRoute, typed DoordashRequest, RestaurantQueries + RestaurantSummary
    ├── feature-business-api/# Business contract: BusinessRoute, typed BusinessRequest, BusinessQueries + BusinessSummary
    └── feature-video-api/   # Video contract: VideoRoute, typed VideoRequest (open feed, set autoplay), VideoAutoplayChoice
server/
└── chat-relay/              # Node/TypeScript WebSocket relay for the chat: rooms, history (SQLite), FCM/HMS/JPush push
```

Features never depend on each other: they share contracts through their `-api` modules, and the build enforces the module rules. See [docs/architecture.md](docs/architecture.md) for the rules, the Gradle setup and the core modules.

## Features

| Feature | What it does | Details |
| --- | --- | --- |
| Country | Countries from a REST API in A–Z sections, live search by name, code or capital, and a detail screen | [docs/features/country.md](docs/features/country.md) |
| DoorDash | Nearby restaurants with likes saved in Room, and a detail screen | [docs/features/doordash.md](docs/features/doordash.md) |
| Business | Yelp pizza and beer places near an address or the device location, with filters, search, likes (DataStore) kept in sync between list and detail | [docs/features/business.md](docs/features/business.md) |
| Videos | TikTok-style vertical feed on ExoPlayer: paging with a load-more page, preloading with two switchable engines (Media3 PreloadManager or a 3-player pool), shared disk cache, saved autoplay setting, fullscreen in landscape | [docs/features/videos.md](docs/features/videos.md) |
| Chat | Rooms by name with search and "name taken, join?", real-time messages with unread badges, resend for failed messages, and FCM/HMS/JPush push while in the background (with a small relay server) | [docs/features/chat.md](docs/features/chat.md) |
| Assistant | On-device chat that understands free-form requests and drives every feature; the same functions are exposed to system agents as AppFunctions | [docs/features/assistant.md](docs/features/assistant.md) |

## Architecture

- **Pattern**: Country and DoorDash use MVVM: Composable screens observe `StateFlow<UIState<T>>` from Hilt `ViewModel`s, user actions call ViewModel functions, and use cases talk to repositories. Business, Videos and Chat use an MVI-style state/action/event contract (`onAction`, events through `ObserveAsEvents`) on the same foundations.
- **DI**: [Hilt](https://dagger.dev/hilt/), with a module per feature (`CountryModule`, `DoordashModule`, `BusinessModule`, `VideoModule`, `ChatModule`), `LocationModule` in `core:location`, `PushModule` in `core:push`, `NetworkMonitorModule` in `core:network`, `PreferenceModule` in `core:shared-lib`, and app-level providers in `AppModule`.
- **Navigation**: [Navigation 3](https://developer.android.com/guide/navigation/navigation-3) with type-safe, `@Serializable` route keys and a custom `Navigator`/`NavigationState` layer in `core:presentation` for a shared bottom-nav + top-app-bar shell.
- **Networking**: Retrofit + OkHttp + Gson, with a custom call adapter (`FlowErrorHandlingCallAdapterFactory`) so repositories return `Flow<T>` and errors surface as typed `RetrofitException`s. The Business feature adds an `AuthInterceptor` that sends the Yelp API key as a `Bearer` token. Chat uses an OkHttp `WebSocket` with JSON frames (kotlinx-serialization), kept open only while the app is in the foreground and online, with backoff reconnects.
- **Errors**: typed `Result<T, E : Error>` / `DataError` in `core:domain` for non-network failures such as location lookup. To fail a `flow {}` with a domain error, throw `ErrorExcept(error)`; `FlowUseCase` unwraps it so the `Failed` output carries the original `Error`. Exceptions that already implement `Error` (e.g. `RetrofitException`) pass through unchanged.
- **Location**: Play Services Fused Location Provider + `Geocoder` (`core:location`). Runtime permission is requested with `rememberLocationPermissionRequester` (`core:presentation`).
- **Persistence**: Room (`MyAppDatabase` in `app`, feature-owned DAOs like `LikedDao` and `ChatDao`) for local state such as liked restaurants and chat rooms/messages. Schemas are exported, and schema changes ship with written migrations (`MIGRATION_2_3` added the chat tables). Liked businesses are a small id set in Jetpack DataStore (the app's `DataStore<Preferences>` from `PreferenceModule` in `core:shared-lib`) through `BusinessLocalRepository`. Video settings live in the video feature's own DataStore file.
- **Video**: Media3 ExoPlayer with HLS, `DefaultPreloadManager` or a pool of players, a `SimpleCache` disk cache, and the `media3-ui-compose` `ContentFrame` surface (a `TextureView`, so it moves correctly inside the pager). Paging 3 feeds the `VerticalPager`.
- **Push**: `core:push` picks a channel per device: FCM when Google Play services are available, otherwise Huawei HMS Push Kit on Huawei phones, otherwise JPush, which routes through Xiaomi, OPPO, vivo, Honor and Meizu's own push channels in mainland China. Without any of these there is no push. Pushes reach features through a Hilt `Set<PushMessageHandler>`.
- **Async**: Kotlin Coroutines/Flow throughout; `FlowUseCase` standardizes the loading/success/error lifecycle for every use case.
- **UI**: Jetpack Compose + Material 3, `kotlinx.collections.immutable` for stable list state, Coil for image loading.

## Configuration

API base URLs and API keys are injected as `BuildConfig` fields via the [Secrets Gradle Plugin](https://github.com/google/secrets-gradle-plugin):

| Key | Used by |
| --- | --- |
| `COUNTRY_SERVER_ENDPOINT` | `feature-country` |
| `DOORDASH_SERVER_ENDPOINT` | `feature-doordash` |
| `YELP_SERVER_ENDPOINT` | `feature-business` |
| `YELP_API_TOKEN` | `feature-business` (`AuthInterceptor`) |
| `CHAT_RELAY_WS_URL` | `feature-chat`: the relay server's WebSocket URL. It defaults to `ws://10.0.2.2:8080/ws` (a local server, seen from the emulator) in the committed `local.defaults.properties` |
| `FIREBASE_APPLICATION_ID`, `FIREBASE_API_KEY`, `FIREBASE_PROJECT_ID`, `FIREBASE_SENDER_ID`, `HMS_APP_ID` | `app` → `core:push`. Optional: read from `local.properties` only, and when they are left out the app builds without push. See [Chat push setup](docs/features/chat.md#push-setup-optional) |
| `JPUSH_APPKEY`, `JPUSH_CHANNEL`, `XIAOMI_APPID`, `XIAOMI_APPKEY`, `OPPO_APPKEY`, `OPPO_APPID`, `OPPO_APPSECRET`, `VIVO_APPKEY`, `VIVO_APPID`, `HONOR_APPID`, `MEIZU_APPKEY`, `MEIZU_APPID` | `app` → `core:push` (JPush and its vendor channels for mainland China). Optional, from `local.properties` only. See [Push in mainland China](docs/features/chat.md#push-in-mainland-china-jpush) |

Define them in a local, git-ignored `secrets.properties` (or `local.properties`) at the project root:

```properties
COUNTRY_SERVER_ENDPOINT=https://gist.githubusercontent.com/ 
DOORDASH_SERVER_ENDPOINT=https://your-doordash-api.example.com/
YELP_SERVER_ENDPOINT=https://api.yelp.com/v3/
YELP_API_TOKEN=your-yelp-fusion-api-key
```

`YELP_API_TOKEN` and the push keys are real credentials: keep them out of source code and only in the git-ignored properties file. For the chat on the emulator, no setting is needed; just start the local server (see [Running the chat locally](#running-the-chat-locally)).

### Permissions

The app declares `INTERNET`, `ACCESS_NETWORK_STATE` (also declared by `core:network` for `NetworkMonitor`), `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION` and `POST_NOTIFICATIONS`. Notifications (Android 13+) are requested the first time the chat's room list opens; without them chat still works but shows no notifications. Location is requested at runtime only when the user chooses "use my location" in the Business feature; if it is denied, a message is shown and the user can still type an address instead. Debug builds also allow plain `ws://` to `10.0.2.2`/`localhost` (`app/src/debug`) so the chat can reach a local server; release builds need `wss://`.

## Tech stack

| Area | Library | Version |
| --- | --- | --- |
| Language | Kotlin | 2.4.21 |
| Build | Android Gradle Plugin / Gradle / KSP | 9.4.0 / 9.9.2 / 2.3.14 |
| Assistant | Jetpack AppFunctions | 1.0.0 |
| UI | Jetpack Compose (BOM) + Material 3 | 2025.12.01 |
| Navigation | Navigation 3 | 1.0.0 |
| DI | Hilt | 2.60.1 |
| Persistence | Room / DataStore Preferences | 2.7.2 / 1.2.1 |
| Video | Media3 (ExoPlayer, HLS, datasource, database, ui-compose) | 1.11.1 |
| Paging | Paging 3 (runtime, compose, testing) | 3.5.3 |
| Networking | Retrofit / OkHttp (incl. WebSocket) | 3.0.0 / 4.12.0 |
| Push | Firebase Cloud Messaging (BOM) / HMS Push Kit / JPush (+ Xiaomi, OPPO, vivo, Honor, Meizu plugins) | 34.0.0 / 6.12.0.300 / 6.3.1 |
| Images | Coil | 3.4.0 |
| Async | Kotlin Coroutines (+ Play Services) | 1.11.0 |
| Location | Play Services Location | 21.4.0 |
| Serialization | Kotlinx Serialization | 1.9.0 |
| Chat server | Node.js (built-in `node:sqlite`) + TypeScript, `ws`, `firebase-admin`, vitest | Node 22.13+ |
| Testing | JUnit 4, kotlinx-coroutines-test, Turbine | 4.13.2 / 1.11.0 / 1.2.0 |
| UI testing | Robolectric, Compose UI Test, Espresso | 4.16 / BOM / 3.7.0 |

## Requirements

- Android Studio with AGP 9.4 support
- JDK 17+ to run Gradle (the code targets Java 17)
- Android SDK platform 37 (compileSdk 37); minSdk 24, targetSdk 36
- Node.js 22.13+, only to run the chat's relay server

## Build & run

```
./gradlew :app:assembleDebug
```

Or open the project in Android Studio and run the `app` configuration.

### Running the chat locally

The chat needs its relay server running. On the emulator no configuration is needed:

1. Start the server and keep this terminal open:
   ```
   cd server/chat-relay
   npm install
   npm run dev
   ```
   Wait for `chat-relay listening on :8080`.
2. Run the app on an emulator and tap the upper floating button.
3. Optional: in a second terminal, add another chat user to talk to:
   ```
   cd server/chat-relay
   npm run peer -- --room "Test" --name Alex
   ```

For a phone on USB, troubleshooting, things to try and resetting, see [Testing locally with the relay server](docs/features/chat.md#testing-locally-with-the-relay-server).

## Testing

There are these kinds of tests:

| Kind | Where | Runs on | Command |
| --- | --- | --- | --- |
| Unit tests | `<module>/src/test` | JVM | `./gradlew testDebugUnitTest` |
| Build logic tests (module dependency rules) | `build-logic/convention/src/test` | JVM | `./gradlew :build-logic:convention:test` |
| UI tests (Compose + Robolectric) | `<module>/src/test` (`*UiTest.kt`) | JVM, no device | `./gradlew testDebugUnitTest` |
| Component instrumented tests (Compose) | `features/feature-business/src/androidTest` | Emulator or device | `./gradlew :feature-business:connectedDebugAndroidTest` |
| End-to-end instrumented tests (Compose + Espresso), Room migration test | `app/src/androidTest` | Emulator or device | `./gradlew :app:connectedDebugAndroidTest` |
| Chat relay server tests (vitest) | `server/chat-relay/test` | Node | `cd server/chat-relay && npm test` |

Run a single module with e.g. `./gradlew :feature-business:testDebugUnitTest`. Reports are written to `<module>/build/reports/tests/testDebugUnitTest/index.html` (JVM) and `app/build/reports/androidTests/connected/debug/index.html` (instrumented).

`connectedDebugAndroidTest` runs on **every** attached device. To use just one, set `ANDROID_SERIAL` (e.g. `ANDROID_SERIAL=emulator-5556 ./gradlew :feature-business:connectedDebugAndroidTest :app:connectedDebugAndroidTest`). Installing needs some free space on the device: an emulator with an almost-full `/data` fails with `install-create ... Unknown failure`.

How the tests are written and what each module's tests cover: [docs/testing.md](docs/testing.md).
