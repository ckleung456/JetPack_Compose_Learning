# Architecture details

[← Back to README](../README.md)

How the modules depend on each other, how the Gradle build is set up, and what each core module holds. The module tree and a short architecture summary are in the [README](../README.md#modules).

## Dependency rules

- **`app`** depends on `core:location`, `core:presentation`, `core:shared-lib`, all five features, and the four feature API modules (for route keys). It owns the `MyAppDatabase` (Room) with its DB/DAO providers in `AppModule`, and the bottom-nav host (`AppFeatureNavigation`) that stitches the Country, DoorDash, Business and Videos nav graphs together (start route: `CountryRoute.Countries`). The host provides `LocalImmersiveMode` and hides the bottom bar and the chat button while a screen asks for fullscreen.
- **Features** each depend on `core:domain`, `core:presentation`, `core:network`, and `core:shared-lib`. Features never depend on each other; they are wired into the app only through navigation entry points and Hilt multibindings. The assistant reaches every feature without depending on any: features contribute an `AssistantSkill` to a Hilt set and take commands from the `AssistantCommandBus` in `core:shared-lib`.
- **Feature API modules** (`feature-country-api`, `feature-doordash-api`, `feature-business-api`, `feature-video-api`) hold what a feature shares:
  - its route keys;
  - its assistant contract: function ids, parameter names, and a typed request (`BusinessRequest.Search("ab")`) whose `toCommand()`/`from()` are the only place argument names are written;
  - a read-only query interface with summary models (`BusinessQueries` / `BusinessSummary`), where agents need data.

  Each feature implementation depends on its own API module and binds the query in Hilt. `feature-assistant` depends only on the API modules, never on a feature implementation. Example phrases, strings and handlers stay in the implementation.
- **`core:location`** and **`core:push`** depend on `core:domain` and `core:shared-lib`.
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
| 2 | `core:presentation`, `core:location`, `core:push` |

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
- **`core:location`** — `FusedLocationAddressProvider`, an implementation of `LocationAddressProvider` that gets the current location from the Fused Location Provider and turns it into an address with `Geocoder`, provided through Hilt's `LocationModule`.
