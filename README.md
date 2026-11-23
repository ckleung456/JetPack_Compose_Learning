# My Application

A native Android app built with Jetpack Compose, showcasing a multi-module architecture with four independent features: a **Country browser**, a **DoorDash-style restaurant list**, a **Yelp-backed "Pizza & Beer" business search** with device-location support and likes, and a **TikTok-style vertical video feed** built on ExoPlayer (Media3) with paging, preloading and two switchable playback engines. An app-wide **in-app assistant** (a floating chat button) understands free-form requests such as "help me look for business starting with ab" and drives every feature. The same functions are exposed to system agents through Jetpack **AppFunctions**. It's structured as a playground for modern Android patterns — Navigation 3, Hilt, Room, DataStore, Paging 3, Media3, Retrofit/Flow, Play Services location, and a layered set of shared core modules.

## Documentation

| Topic | Where |
| --- | --- |
| Features in depth | [Country](docs/features/country.md) · [DoorDash](docs/features/doordash.md) · [Business](docs/features/business.md) · [Videos](docs/features/videos.md) · [Assistant](docs/features/assistant.md) |
| Module dependency rules, Gradle convention plugins, core modules | [docs/architecture.md](docs/architecture.md) |
| Test approach and coverage | [docs/testing.md](docs/testing.md) |
| Refreshing the screenshots | [docs/screenshots/README.md](docs/screenshots/README.md) |

## Screenshots

Captured from the debug build on a Pixel 10 Pro emulator (Android 17, 1280×2856, dark theme) using live API data (the video feed uses public sample clips). The chat button floats at the bottom right of every screen.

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
│   ├── shared-lib/          # FlowUseCase, ObserveAsEvents, location permission helpers, utilities, AssistantCommandBus, text matching, SharedPreferences/DataStore providers
│   └── location/            # FusedLocationAddressProvider (Play Services + Geocoder) and its Hilt LocationModule
└── features/
    ├── feature-country/     # Browse countries fetched from a REST API, search, and view details
    ├── feature-doordash/    # Browse nearby restaurants, like/unlike them (persisted locally)
    ├── feature-business/    # Search nearby pizza & beer spots on Yelp, filter/search, like, view details
    ├── feature-video/       # TikTok-style vertical video feed: ExoPlayer, paging, preloading, autoplay and engine settings
    ├── feature-assistant/   # In-app assistant: on-device NLU, command executor, floating chat UI, AppFunction service
    ├── feature-country-api/ # Countries contract: CountryRoute, typed CountryRequest, CountryQueries + CountrySummary
    ├── feature-doordash-api/# DoorDash contract: DoordashRoute, typed DoordashRequest, RestaurantQueries + RestaurantSummary
    ├── feature-business-api/# Business contract: BusinessRoute, typed BusinessRequest, BusinessQueries + BusinessSummary
    └── feature-video-api/   # Video contract: VideoRoute, typed VideoRequest (open feed, set autoplay), VideoAutoplayChoice
```

Features never depend on each other: they share contracts through their `-api` modules, and the build enforces the module rules. See [docs/architecture.md](docs/architecture.md) for the rules, the Gradle setup and the core modules.

## Features

| Feature | What it does | Details |
| --- | --- | --- |
| Country | Countries from a REST API in A–Z sections, live search by name, code or capital, and a detail screen | [docs/features/country.md](docs/features/country.md) |
| DoorDash | Nearby restaurants with likes saved in Room, and a detail screen | [docs/features/doordash.md](docs/features/doordash.md) |
| Business | Yelp pizza and beer places near an address or the device location, with filters, search, likes (DataStore) kept in sync between list and detail | [docs/features/business.md](docs/features/business.md) |
| Videos | TikTok-style vertical feed on ExoPlayer: paging with a load-more page, preloading with two switchable engines (Media3 PreloadManager or a 3-player pool), shared disk cache, saved autoplay setting, fullscreen in landscape | [docs/features/videos.md](docs/features/videos.md) |
| Assistant | On-device chat that understands free-form requests and drives every feature; the same functions are exposed to system agents as AppFunctions | [docs/features/assistant.md](docs/features/assistant.md) |

## Architecture

- **Pattern**: Country and DoorDash use MVVM: Composable screens observe `StateFlow<UIState<T>>` from Hilt `ViewModel`s, user actions call ViewModel functions, and use cases talk to repositories. Business and Videos use an MVI-style state/action/event contract (`onAction`, events through `ObserveAsEvents`) on the same foundations.
- **DI**: [Hilt](https://dagger.dev/hilt/), with a module per feature (`CountryModule`, `DoordashModule`, `BusinessModule`, `VideoModule`), `LocationModule` in `core:location`, `NetworkMonitorModule` in `core:network`, `PreferenceModule` in `core:shared-lib`, and app-level providers in `AppModule`.
- **Navigation**: [Navigation 3](https://developer.android.com/guide/navigation/navigation-3) with type-safe, `@Serializable` route keys and a custom `Navigator`/`NavigationState` layer in `core:presentation` for a shared bottom-nav + top-app-bar shell.
- **Networking**: Retrofit + OkHttp + Gson, with a custom call adapter (`FlowErrorHandlingCallAdapterFactory`) so repositories return `Flow<T>` and errors surface as typed `RetrofitException`s. The Business feature adds an `AuthInterceptor` that sends the Yelp API key as a `Bearer` token.
- **Errors**: typed `Result<T, E : Error>` / `DataError` in `core:domain` for non-network failures such as location lookup. To fail a `flow {}` with a domain error, throw `ErrorExcept(error)`; `FlowUseCase` unwraps it so the `Failed` output carries the original `Error`. Exceptions that already implement `Error` (e.g. `RetrofitException`) pass through unchanged.
- **Location**: Play Services Fused Location Provider + `Geocoder` (`core:location`). Runtime permission is requested with `rememberLocationPermissionRequester` (`core:presentation`).
- **Persistence**: Room (`MyAppDatabase` in `app`, feature-owned DAOs like `LikedDao`) for local state such as liked restaurants. Liked businesses are a small id set in Jetpack DataStore (the app's `DataStore<Preferences>` from `PreferenceModule` in `core:shared-lib`) through `BusinessLocalRepository`. Video settings live in the video feature's own DataStore file.
- **Video**: Media3 ExoPlayer with HLS, `DefaultPreloadManager` or a pool of players, a `SimpleCache` disk cache, and the `media3-ui-compose` `ContentFrame` surface (a `TextureView`, so it moves correctly inside the pager). Paging 3 feeds the `VerticalPager`.
- **Async**: Kotlin Coroutines/Flow throughout; `FlowUseCase` standardizes the loading/success/error lifecycle for every use case.
- **UI**: Jetpack Compose + Material 3, `kotlinx.collections.immutable` for stable list state, Coil for image loading.

## Configuration

API base URLs and API keys are injected as `BuildConfig` fields via the [Secrets Gradle Plugin](https://github.com/google/secrets-gradle-plugin):

| Key | Used by |
| --- | --- |
| `COUNTRY_SERVER_ENDPOINT` | `feature-video` | **Data:** `FakeVideoRemoteDataSource` (stable pages, end of feed, total only when configured, delay, failure rate, every sample is a direct media URL), `VideoPagingSource` (items before/after, unknown total, prepend without overlap, end, errors), `VideoRepositoryImpl` (pages load in order, opens around a restored index, grows a page at a time without a total), `VideoSettingsRepositoryImpl` (defaults, saved values survive a new repository). **Use cases:** one test class each (feed start index, settings stream and read failure, autoplay and engine saved once, failures reported). **Player:** `PoolWindowCalculator`, `DistanceTargetStatusControl`, `PreloadConfig`, both real engines under Robolectric. **ViewModel:** window handed to the engine, autoplay on/off, play/pause kept when neighbours load, plays only while started, position saved, process-death restore, engine switch carries index and position, load-more page pauses and the next page's first video plays, settings read failure falls back to defaults, network regain retries, save failures, assistant commands on a real bus. **UI:** settled page reported with its window, autoplay toggle and settings button, settings sheet, play icon and tap, item error, feed error, offline banner, fullscreen hides controls, load-more loading/retry/end pages. **Assistant:** `VideoRequest` round trips, skill catalog checks |
| `feature-country` |
| `DOORDASH_SERVER_ENDPOINT` | `feature-doordash` |
| `YELP_SERVER_ENDPOINT` | `feature-business` |
| `YELP_API_TOKEN` | `feature-business` (`AuthInterceptor`) |

Define them in a local, git-ignored `secrets.properties` (or `local.properties`) at the project root:

```properties
COUNTRY_SERVER_ENDPOINT=https://your-country-api.example.com/
DOORDASH_SERVER_ENDPOINT=https://your-doordash-api.example.com/
YELP_SERVER_ENDPOINT=https://api.yelp.com/v3/
YELP_API_TOKEN=your-yelp-fusion-api-key
```

`YELP_API_TOKEN` is a real credential - never hardcode it in source, only in the git-ignored properties file.

### Permissions

The app declares `INTERNET`, `ACCESS_NETWORK_STATE` (also declared by `core:network` for `NetworkMonitor`), `ACCESS_COARSE_LOCATION`, and `ACCESS_FINE_LOCATION`. Location is requested at runtime only when the user chooses "use my location" in the Business feature; if it is denied, a message is shown and the user can still type an address instead.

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
| Networking | Retrofit / OkHttp | 3.0.0 / 4.12.0 |
| Images | Coil | 3.4.0 |
| Async | Kotlin Coroutines (+ Play Services) | 1.11.0 |
| Location | Play Services Location | 21.4.0 |
| Serialization | Kotlinx Serialization | 1.9.0 |
| Testing | JUnit 4, kotlinx-coroutines-test, Turbine | 4.13.2 / 1.11.0 / 1.2.0 |
| UI testing | Robolectric, Compose UI Test, Espresso | 4.16 / BOM / 3.7.0 |

## Requirements

- Android Studio with AGP 9.4 support
- JDK 17+ to run Gradle (the code targets Java 17)
- Android SDK platform 37 (compileSdk 37); minSdk 24, targetSdk 36

## Build & run

```
./gradlew :app:assembleDebug
```

Or open the project in Android Studio and run the `app` configuration.

## Testing

There are three kinds of tests:

| Kind | Where | Runs on | Command |
| --- | --- | --- | --- |
| Unit tests | `<module>/src/test` | JVM | `./gradlew testDebugUnitTest` |
| Build logic tests (module dependency rules) | `build-logic/convention/src/test` | JVM | `./gradlew :build-logic:convention:test` |
| UI tests (Compose + Robolectric) | `<module>/src/test` (`*UiTest.kt`) | JVM, no device | `./gradlew testDebugUnitTest` |
| Component instrumented tests (Compose) | `features/feature-business/src/androidTest` | Emulator or device | `./gradlew :feature-business:connectedDebugAndroidTest` |
| End-to-end instrumented tests (Compose + Espresso) | `app/src/androidTest` | Emulator or device | `./gradlew :app:connectedDebugAndroidTest` |

Run a single module with e.g. `./gradlew :feature-business:testDebugUnitTest`. Reports are written to `<module>/build/reports/tests/testDebugUnitTest/index.html` (JVM) and `app/build/reports/androidTests/connected/debug/index.html` (instrumented).

`connectedDebugAndroidTest` runs on **every** attached device. To use just one, set `ANDROID_SERIAL` (e.g. `ANDROID_SERIAL=emulator-5556 ./gradlew :feature-business:connectedDebugAndroidTest :app:connectedDebugAndroidTest`). Installing needs some free space on the device: an emulator with an almost-full `/data` fails with `install-create ... Unknown failure`.

How the tests are written and what each module's tests cover: [docs/testing.md](docs/testing.md).
