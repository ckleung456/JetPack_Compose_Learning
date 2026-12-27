# Architecture details

[← Back to README](../README.md)

The patterns and libraries the app is built on, how the modules depend on each other, how the Gradle build is set up, and what each core module holds. The module tree is in the [README](../README.md#modules).

## Patterns

- **Pattern**: Country and DoorDash use MVVM: Composable screens observe `StateFlow<UIState<T>>` from Hilt `ViewModel`s, user actions call ViewModel functions, and use cases talk to repositories. Business, Videos, Chat, Auth and Settings use an MVI-style state/action/event contract (`onAction`, events through `ObserveAsEvents`) on the same foundations. Composables only render state and send actions. ViewModels own the state, and use cases make the business decisions (for example `ObserveAppGateUseCase` decides between the server question, sign in and the app).
- **DI**: [Hilt](https://dagger.dev/hilt/), with a module per feature (`CountryModule`, `DoordashModule`, `BusinessModule`, `VideoModule`, `ChatModule`, `AuthFeatureModule`, `SettingsModule`), `AuthBindings` in `core:auth`, `LocationModule` in `core:location`, `PushModule` in `core:push`, `NetworkMonitorModule` in `core:network`, `PreferenceModule` in `core:shared-lib`, and app-level providers in `AppModule`. Features plug into shared screens through Hilt sets: `SettingsSection`, `AssistantSkill`, `PushMessageHandler`, `SignOutHook` and `ModeChangeHook`.
- **Navigation**: [Navigation 3](https://developer.android.com/guide/navigation/navigation-3) with type-safe, `@Serializable` route keys and a custom `Navigator`/`NavigationState` layer in `core:presentation` for a shared bottom-nav + top-app-bar shell. The top bar's settings gear comes from `LocalShellActions`.
- **Networking**: Retrofit + OkHttp + Gson, with a custom call adapter (`FlowErrorHandlingCallAdapterFactory`) so repositories return `Flow<T>` and errors surface as typed `RetrofitException`s. The Business feature adds an `AuthInterceptor` that sends the Yelp API key as a `Bearer` token. In server mode, `core:auth` adds the access token to relay requests and refreshes it silently (interceptor + authenticator). Chat uses an OkHttp `WebSocket` with JSON frames (kotlinx-serialization), kept open only while the app is in the foreground and online, with backoff reconnects.
- **Errors**: typed `Result<T, E : Error>` / `DataError` in `core:domain` for non-network failures such as location lookup. To fail a `flow {}` with a domain error, throw `ErrorExcept(error)`; `FlowUseCase` unwraps it so the `Failed` output carries the original `Error`. Exceptions that already implement `Error` (e.g. `RetrofitException`) pass through unchanged.
- **Location**: Play Services Fused Location Provider + `Geocoder` (`core:location`). Runtime permission is requested with `rememberLocationPermissionRequester` (`core:presentation`).
- **Persistence**: Room (`MyAppDatabase` in `app`, feature-owned DAOs like `LikedDao` and `ChatDao`) for local state such as liked restaurants and chat rooms/messages. Schemas are exported, and schema changes ship with written migrations (`MIGRATION_2_3` added the chat tables). Liked businesses are a small id set in Jetpack DataStore (the app's `DataStore<Preferences>` from `PreferenceModule` in `core:shared-lib`) through `BusinessLocalRepository`. Video settings live in the video feature's own DataStore file. Tokens are encrypted with an Android Keystore key before they reach DataStore. The fingerprint sign-in password uses a separate, biometric-bound key.
- **Video**: Media3 ExoPlayer with HLS, `DefaultPreloadManager` or a pool of players, a `SimpleCache` disk cache, and the `media3-ui-compose` `ContentFrame` surface (a `TextureView`, so it moves correctly inside the pager). Paging 3 feeds the `VerticalPager`.
- **Push**: `core:push` picks a channel per device: FCM when Google Play services are available, otherwise Huawei HMS Push Kit on Huawei phones, otherwise JPush, which routes through Xiaomi, OPPO, vivo, Honor and Meizu's own push channels in mainland China. Without any of these there is no push. Pushes reach features through a Hilt `Set<PushMessageHandler>`.
- **Async**: Kotlin Coroutines/Flow throughout; `FlowUseCase` standardizes the loading/success/error lifecycle for every use case. `flowWork` produces the in-between data (it may be built from another use case's outputs, each handled explicitly) and `onSucceedDataHandling` maps each item to the final result. ViewModels collect a use case and handle every output (`Progress` / `Success` / `Failed`) rather than waiting for the last one, so busy states and failures always show. Map in `onSucceedDataHandling` when the work's value is a different type from what callers need (a repository type, a grant of which only the user is needed). Leave it a pass-through when the value already is the result, and don't add a type only to carry values from `flowWork` to the mapping. Decisions stay in a private function of the use case. Two exceptions: when repeats are dropped by the mapped value (several connection states all mean "offline"), mapping stays in `flowWork`, before `distinctUntilChanged`; and a use case never builds a screen's state: it returns its data (the country search returns the matches) and the ViewModel puts it into its state.
- **UI**: Jetpack Compose + Material 3, `kotlinx.collections.immutable` for stable list state, Coil for image loading.

Library versions are in [tech-stack.md](tech-stack.md).

## Dependency rules

- **`app`** depends on `core:location`, `core:presentation`, `core:shared-lib`, `core:auth`, every feature, and the feature API modules (for route keys). In front of everything, `AppRoot` renders the gate state its ViewModel builds from `ObserveAppGateUseCase`: the "have you started the local server?" question on first launch, a splash while the session is restored, the auth screens while signed out in server mode, and the app once signed in or without the server ([Auth](features/auth.md)). It provides `LocalShellActions`, whose `openSettings` puts the Settings gear in every `AppTopBar` ([Settings](features/settings.md)). It owns the `MyAppDatabase` (Room) with its DB/DAO providers in `AppModule`, and the bottom-nav host (`AppFeatureNavigation`) that stitches the Country, DoorDash, Business and Videos nav graphs together (start route: `CountryRoute.Countries`). The host provides `LocalImmersiveMode` and hides the bottom bar and the chat button while a screen asks for fullscreen.
- **Features** each depend on `core:domain`, `core:presentation`, `core:network`, and `core:shared-lib`. Features that need the session or the server mode (`feature-auth`, `feature-chat`, `feature-business`) also depend on `core:auth`. Features never depend on each other; they are wired into the app only through navigation entry points and Hilt multibindings. The Settings screen is built the same way: features contribute a `SettingsSection` (from `core:presentation`) to a Hilt set. The assistant reaches every feature without depending on any: features contribute an `AssistantSkill` to a Hilt set and take commands from the `AssistantCommandBus` in `core:shared-lib`.
- **Feature API modules** (`feature-country-api`, `feature-doordash-api`, `feature-business-api`, `feature-video-api`, `feature-auth-api`, `feature-settings-api`) hold what a feature shares:
  - its route keys;
  - its assistant contract: function ids, parameter names, and a typed request (`BusinessRequest.Search("ab")`) whose `toCommand()`/`from()` are the only place argument names are written;
  - a read-only query interface with summary models (`BusinessQueries` / `BusinessSummary`), where agents need data.

  Each feature implementation depends on its own API module and binds the query in Hilt. `feature-assistant` depends only on the API modules, never on a feature implementation. Example phrases, strings and handlers stay in the implementation.
- **`core:location`** and **`core:push`** depend on `core:domain` and `core:shared-lib`. **`core:auth`** depends on `core:network` (which brings `core:domain`) and `core:shared-lib`.
- **`core:network`**, **`core:presentation`**, and **`core:shared-lib`** expose `core:domain` via `api`. `core:domain` depends on nothing.

These rules are **enforced by the build**, so the module graph can't form a cycle. The `myapp.module.rules` plugin (applied by every module through its convention plugin) checks each `project(...)` dependency as it is declared and fails at configuration time with the reason, e.g.:

```
Module dependency rule broken: :feature-business -> :feature-country (in 'implementation'):
feature modules must not depend on another feature's implementation (:feature-country);
depend on its API module (:feature-country-api) or move shared code to a :core module
```

| From | May depend on |
| --- | --- |
| `:app` | anything |
| `:feature-<name>` (implementation) | `:core:*` and any feature API module (its own or another feature's); never another feature's implementation |
| `:feature-<name>-api` | `:core:*` only; no feature implementations and no other API modules |
| `:core:*` | core modules in a **lower** layer only |
| anything | never `:app` |

**Sharing between features.** When one feature needs data or types from another, put that contract (domain models, interfaces, Navigation 3 route keys) in an API module, e.g. `:feature-country-api` (or `:feature:country:api` with nested paths). Create it with the `myapp.android.feature.api` convention plugin: a light Android library with kotlinx.serialization and `:core:domain`, without Compose, Hilt or the network setup. `:feature-country` implements the contract and other features depend only on the API:

```kotlin
// features/feature-country-api/build.gradle.kts
plugins { alias(libs.plugins.myapp.android.featureApi) }
android { namespace = "com.example.feature.country.api" }

// features/feature-business/build.gradle.kts
dependencies { implementation(project(":feature-country-api")) }
```

Include it in `settings.gradle.kts` like the other features. The implementation behind the API (e.g. a Hilt binding in `:feature-country`) reaches the other feature at runtime through `:app`, which depends on every feature.

Core layers (defined in `build-logic/.../ModuleRules.kt`):

| Layer | Modules |
| --- | --- |
| 0 | `core:domain` |
| 1 | `core:network`, `core:shared-lib` |
| 2 | `core:presentation`, `core:location`, `core:push`, `core:auth` |

Why there can't be a cycle: core edges always point to a lower layer, API modules point only to core, feature implementations point only to core and API modules, and only `:app` points to an implementation. A new core module must be added to `ModuleRules.coreLayers` with its layer; the build tells you if it's missing.

## Gradle setup

Module build files only declare what is specific to them. Everything shared lives in convention plugins in `build-logic` (an included build, registered with `includeBuild("build-logic")` in `settings.gradle.kts`). All versions come from `gradle/libs.versions.toml`, including the convention plugin ids.

| Plugin | Applies | Used by |
| --- | --- | --- |
| `myapp.android.application` | AGP application (with AGP 9's built-in Kotlin), compileSdk 37, targetSdk 36, minSdk 24, Java/JVM 17, release build type, module rules | `app` |
| `myapp.android.library` | AGP library (built-in Kotlin), the same SDK/JVM settings, consumer ProGuard rules, module rules | every `core` module |
| `myapp.android.compose` | Compose compiler, `buildFeatures.compose`, Compose BOM for main/test/androidTest, `ui-test-manifest`, Android resources in unit tests | `app`, `core:presentation`, `core:shared-lib` |
| `myapp.android.hilt` | Hilt + KSP with `hilt-android`/`hilt-compiler` | `app`, `core:network`, `core:shared-lib`, `core:location` |
| `myapp.android.room` | KSP with Room runtime/ktx/compiler | `app`, `feature-doordash` |
| `myapp.android.feature` | library + compose + hilt, kotlinx.serialization, the secrets plugin with `BuildConfig`, the core modules, and the common feature and test libraries | every `feature-*` module |
| `myapp.android.feature.api` | library + kotlinx.serialization, with `:core:domain` and Navigation 3 runtime (for route keys) exposed via `api` | `feature-country-api`, `feature-doordash-api`, `feature-business-api`, `feature-video-api` |
| `myapp.module.rules` | The dependency rules above | applied by the application and library plugins |

Shared settings applied to every module:
- `testInstrumentationRunner`, `unitTests.isReturnDefaultValues = true`, and the `junit`, `androidx-junit`, and `espresso-core` test dependencies.
- Kotlin 2.4+ applies an annotation on a constructor `val` (e.g. `@StringRes`) to both the parameter and the property by default, so no extra compiler flag is needed.
- AGP 9's `CommonExtension` is not generic and exposes `defaultConfig`, `compileOptions` and `testOptions` as properties, so the convention plugins configure them with `.apply {}` rather than DSL blocks.

`gradle.properties` turns on parallel builds, the build cache, and the configuration cache, and gives the Gradle daemon a 4 GB heap (KSP and dex merging run in parallel).

The rules have unit tests: `./gradlew :build-logic:convention:test`.

## Core modules

- **`core:domain`** — framework-free contracts:
  - Typed `Result<T, E : Error>` (`Success` / `Error`) and `EmptyResult<E>`
  - `DataError` with a `Kind` (`NETWORK` / `CONVERSION` / `HTTP` / `UNEXPECTED`)
  - `UseCaseOutputWithStatus` (`Progress → Success/Failed`)
  - `LocationAddressProvider` interface
  - Assistant contracts: `AssistantSkill`, `AssistantFunctionSpec`/`ParamSpec`/`ParamType`, `AssistantCommand`, `AssistantOutcome`, `AssistantMessage`, `AppDestination`
- **`core:network`** — a Retrofit `CallAdapterFactory` (`FlowErrorHandlingCallAdapterFactory`) that maps network calls into `Flow` + typed `RetrofitException`. Also `NetworkMonitor` (`isOnline: Flow<Boolean>`), implemented by `ConnectivityNetworkMonitor` over `ConnectivityManager` callbacks and bound app-wide by `NetworkMonitorModule`; the module declares `ACCESS_NETWORK_STATE` for it. The video feed uses it to show an offline banner and retry failed loads when the connection returns.
- **`core:presentation`** — Compose building blocks (`SearchBarView`, `ErrorView`, `LoadingViews`, `ListItemViews`, `ImageLoader`, `BottomNavigationBar`, `AppTopBar`, `UIStatefulContent`, etc.), the `UIState<T>` sealed type (`Loading` / `Success` / `Error` / `Default`), error-to-UI mapping, `rememberLocationPermissionRequester`, Navigation 3 plumbing (`Navigator`, `NavigationState`, polymorphic route serialization), and screen-level effects: `LocalImmersiveMode`/`ImmersiveModeState` (lets a screen ask the app shell to hide its chrome), `FullscreenEffect` (hides the system bars and sets immersive mode) and `KeepScreenOnEffect`.
- **`core:shared-lib`** — `FlowUseCase` (turns a suspend/Flow data call into a `UseCaseOutputWithStatus` stream), `ObserveAsEvents` for one-off UI events, location permission/enabled helpers, and general utilities. `PreferenceModule` provides the app's `SharedPreferences` and a `DataStore<Preferences>` (`MY_APP_PREFS`, replaced with empty preferences if the file is corrupt). Also the assistant plumbing: `AssistantCommandBus` with `ObserveAssistantCommandsUseCase`/`ReportAssistantOutcomeUseCase`, and pure text tools (`TextNormalizer`, `LightStemmer`, `EditDistance`, `FuzzyMatcher`) used by the NLU and by features to find items by a loosely typed name.
- **`core:push`** — push channels for features that need background delivery. `PushProviderSelector` picks a channel per device: FCM (Google Play services), HMS Push Kit (Huawei without Google Play services, including mainland China), or JPush (Xiaomi, OPPO, vivo, Honor and Meizu phones in mainland China, through each brand's own push channel). `PushManager` fetches the token into `PushTokenRepository`. `AppFirebaseMessagingService`, `AppHmsMessageService` and `AppJPushReceiver` hand payloads to every matching `PushMessageHandler` in a Hilt set. Credentials come from the app's `PushConfig` (read from `local.properties`); a channel without them is off.
- **`core:auth`** — the server mode and the session, shared by every feature that calls the relay server: `ServerModeRepository` (`AppMode` UNSET/LOCAL/SERVER, read through `AppModeProvider`, with a Hilt set of `ModeChangeHook`s run on a switch), `BiometricCredentialStore` (the password for fingerprint sign-in, under a biometric-bound Keystore key), `SessionManager` (tokens in memory, restored once per process from an Android Keystore–encrypted DataStore, single-flight refresh), `AuthHeaderInterceptor` + `TokenAuthenticator` behind an `@AuthenticatedClient` OkHttp client, `AccountService` (sign out, sign out everywhere, rename), the read-only `SessionStateProvider` / `AccountActions` contracts, and a Hilt set of `SignOutHook`s through which features wipe their data on sign out. See [Auth](features/auth.md).
- **`core:location`** — `FusedLocationAddressProvider`, an implementation of `LocationAddressProvider` that gets the current location from the Fused Location Provider and turns it into an address with `Geocoder`, provided through Hilt's `LocationModule`.
