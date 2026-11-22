# My Application

A native Android app built with Jetpack Compose, showcasing a multi-module architecture with three independent features: a **Country browser**, a **DoorDash-style restaurant list**, and a **Yelp-backed "Pizza & Beer" business search** with device-location support and likes. An app-wide **in-app assistant** (a floating chat button) understands free-form requests such as "help me look for business starting with ab" and drives every feature. The same functions are exposed to system agents through Jetpack **AppFunctions**. It's structured as a playground for modern Android patterns — Navigation 3, Hilt, Room, Retrofit/Flow, Play Services location, and a layered set of shared core modules.

## Screenshots

Captured from the debug build on a Pixel 10 Pro emulator (Android 17, 1280×2856, dark theme) using live API data. The chat button floats at the bottom right of every screen.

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

### Assistant

| Chat | Search from another tab | Find at an address | With the keyboard |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/assistant-chat.png" width="200" alt="Assistant chat box open over the Countries list with a greeting and suggestion chips"> | <img src="docs/screenshots/assistant-search.png" width="200" alt="Asked 'help me look for business starting with ab' on Countries; Business opened with 'ab' in its search field"> | <img src="docs/screenshots/assistant-find.png" width="200" alt="Asked 'find business of pizza at location 500 Howard Street'; Business moved to that address and the reply lists the pizza places"> | <img src="docs/screenshots/assistant-keyboard.png" width="200" alt="Chat box with the keyboard open; its top stays in place and the input sits just above the keyboard"> |
| Tap the chat button; starter chips suggest what to ask | Opens the right tab and runs the action there | Moves Business to the address, applies the category and name text, and replies with the matches | The box keeps its top edge; only its bottom follows the keyboard |

To refresh these, install the debug build (`./gradlew :app:installDebug`), open each page, and capture it with `adb exec-out screencap -p > docs/screenshots/<name>.png`. Lock the emulator to portrait first (`adb shell settings put system accelerometer_rotation 0` and `adb shell settings put system user_rotation 0`) and switch to dark theme (`adb shell cmd uimode night yes`) so the images match. Close the on-screen keyboard with its own collapse button rather than Back, since Back also navigates the app.

## Modules

```
MyApplication/
├── build-logic/             # Included build with the Gradle convention plugins and module dependency rules
├── app/                     # Application shell: DI wiring, Room DB, top-level navigation, theme, app shell ↔ assistant bridge
├── core/
│   ├── domain/              # Pure contracts: Result/EmptyResult, DataError/Kind, UseCaseOutputWithStatus, LocationAddressProvider, assistant contracts
│   ├── network/             # Retrofit FlowErrorHandlingCallAdapterFactory + typed RetrofitException
│   ├── presentation/        # Compose components, UIState, error mapping, location permission requester, Navigation 3 plumbing
│   ├── shared-lib/          # FlowUseCase, ObserveAsEvents, location permission helpers, utilities, AssistantCommandBus, text matching
│   └── location/            # FusedLocationAddressProvider (Play Services + Geocoder) and its Hilt LocationModule
└── features/
    ├── feature-country/     # Browse countries fetched from a REST API, search, and view details
    ├── feature-doordash/    # Browse nearby restaurants, like/unlike them (persisted locally)
    ├── feature-business/    # Search nearby pizza & beer spots on Yelp, filter/search, like, view details
    ├── feature-assistant/   # In-app assistant: on-device NLU, command executor, floating chat UI, AppFunction service
    ├── feature-country-api/ # Countries contract: CountryRoute, typed CountryRequest, CountryQueries + CountrySummary
    ├── feature-doordash-api/# DoorDash contract: DoordashRoute, typed DoordashRequest, RestaurantQueries + RestaurantSummary
    └── feature-business-api/# Business contract: BusinessRoute, typed BusinessRequest, BusinessQueries + BusinessSummary
```

### Dependency rules

- **`app`** depends on `core:location`, `core:presentation`, `core:shared-lib`, all four features, and the three feature API modules (for route keys). It owns the `MyAppDatabase` (Room), app-wide Hilt modules (`AppModule`/`AppQualifiers`: dispatchers, `SharedPreferences`, DB/DAO providers), and the bottom-nav host (`AppFeatureNavigation`) that stitches the Country, DoorDash, and Business nav graphs together (start route: `CountryRoute.Countries`).
- **Features** each depend on `core:domain`, `core:presentation`, `core:network`, and `core:shared-lib`. Features never depend on each other; they are wired into the app only through navigation entry points and Hilt multibindings. The assistant reaches every feature without depending on any: features contribute an `AssistantSkill` to a Hilt set and take commands from the `AssistantCommandBus` in `core:shared-lib`.
- **Feature API modules** (`feature-country-api`, `feature-doordash-api`, `feature-business-api`) hold what a feature shares:
  - its route keys;
  - its assistant contract: function ids, parameter names, and a typed request (`BusinessRequest.Search("ab")`) whose `toCommand()`/`from()` are the only place argument names are written;
  - a read-only query interface with summary models (`BusinessQueries` / `BusinessSummary`).

  Each feature implementation depends on its own API module and binds the query in Hilt. `feature-assistant` depends only on the API modules, never on a feature implementation. Example phrases, strings and handlers stay in the implementation.
- **`core:location`** depends on `core:domain` and `core:shared-lib`.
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
| 2 | `core:presentation`, `core:location` |

Why there can't be a cycle: core edges always point to a lower layer, API modules point only to core, feature implementations point only to core and API modules, and only `:app` points to an implementation. A new core module must be added to `ModuleRules.coreLayers` with its layer; the build tells you if it's missing.

### Gradle setup

Module build files only declare what is specific to them. Everything shared lives in convention plugins in `build-logic` (an included build, registered with `includeBuild("build-logic")` in `settings.gradle.kts`). All versions come from `gradle/libs.versions.toml`, including the convention plugin ids.

| Plugin | Applies | Used by |
| --- | --- | --- |
| `myapp.android.application` | AGP application (with AGP 9's built-in Kotlin), compileSdk 37, targetSdk 36, minSdk 24, Java/JVM 17, release build type, module rules | `app` |
| `myapp.android.library` | AGP library (built-in Kotlin), the same SDK/JVM settings, consumer ProGuard rules, module rules | every `core` module |
| `myapp.android.compose` | Compose compiler, `buildFeatures.compose`, Compose BOM for main/test/androidTest, `ui-test-manifest`, Android resources in unit tests | `app`, `core:presentation`, `core:shared-lib` |
| `myapp.android.hilt` | Hilt + KSP with `hilt-android`/`hilt-compiler` | `app`, `core:network`, `core:shared-lib`, `core:location` |
| `myapp.android.room` | KSP with Room runtime/ktx/compiler | `app`, `feature-doordash` |
| `myapp.android.feature` | library + compose + hilt, kotlinx.serialization, the secrets plugin with `BuildConfig`, the core modules, and the common feature and test libraries | every `feature-*` module |
| `myapp.android.feature.api` | library + kotlinx.serialization, with `:core:domain` and Navigation 3 runtime (for route keys) exposed via `api` | `feature-country-api`, `feature-doordash-api`, `feature-business-api` |
| `myapp.module.rules` | The dependency rules above | applied by the application and library plugins |

Shared settings applied to every module:
- `testInstrumentationRunner`, `unitTests.isReturnDefaultValues = true`, and the `junit`, `androidx-junit`, and `espresso-core` test dependencies.
- Kotlin 2.4+ applies an annotation on a constructor `val` (e.g. `@StringRes`) to both the parameter and the property by default, so no extra compiler flag is needed.
- AGP 9's `CommonExtension` is not generic and exposes `defaultConfig`, `compileOptions` and `testOptions` as properties, so the convention plugins configure them with `.apply {}` rather than DSL blocks.

`gradle.properties` turns on parallel builds, the build cache, and the configuration cache, and gives the Gradle daemon a 4 GB heap (KSP and dex merging run in parallel).

The rules have unit tests: `./gradlew :build-logic:convention:test`.

### Core modules

- **`core:domain`** — framework-free contracts:
  - Typed `Result<T, E : Error>` (`Success` / `Error`) and `EmptyResult<E>`
  - `DataError` with a `Kind` (`NETWORK` / `CONVERSION` / `HTTP` / `UNEXPECTED`)
  - `UseCaseOutputWithStatus` (`Progress → Success/Failed`)
  - `LocationAddressProvider` interface
  - Assistant contracts: `AssistantSkill`, `AssistantFunctionSpec`/`ParamSpec`/`ParamType`, `AssistantCommand`, `AssistantOutcome`, `AssistantMessage`, `AppDestination`
- **`core:network`** — a Retrofit `CallAdapterFactory` (`FlowErrorHandlingCallAdapterFactory`) that maps network calls into `Flow` + typed `RetrofitException`.
- **`core:presentation`** — Compose building blocks (`SearchBarView`, `ErrorView`, `LoadingViews`, `ListItemViews`, `ImageLoader`, `BottomNavigationBar`, `AppTopBar`, `UIStatefulContent`, etc.), the `UIState<T>` sealed type (`Loading` / `Success` / `Error` / `Default`), error-to-UI mapping, `rememberLocationPermissionRequester`, and Navigation 3 plumbing (`Navigator`, `NavigationState`, polymorphic route serialization).
- **`core:shared-lib`** — `FlowUseCase` (turns a suspend/Flow data call into a `UseCaseOutputWithStatus` stream), `ObserveAsEvents` for one-off UI events, location permission/enabled helpers, and general utilities. Also the assistant plumbing: `AssistantCommandBus` with `ObserveAssistantCommandsUseCase`/`ReportAssistantOutcomeUseCase`, and pure text tools (`TextNormalizer`, `LightStemmer`, `EditDistance`, `FuzzyMatcher`) used by the NLU and by features to find items by a loosely typed name.
- **`core:location`** — `FusedLocationAddressProvider`, an implementation of `LocationAddressProvider` that gets the current location from the Fused Location Provider and turns it into an address with `Geocoder`, provided through Hilt's `LocationModule`.

## Features

### Country
- Fetches a list of countries from a REST endpoint (`CountryApis`) via `GetCountriesUseCase`.
- Renders an alphabetically-sectioned list (`CountryItem.Letter` / `CountryItem.CountryInfo`) with a live search bar that filters by name, code, or capital.
- Tapping a country opens a detail screen.
- List state survives process death via `SavedStateHandle`.

### DoorDash (restaurants)
- Fetches nearby restaurants by lat/lng (`GetNearByRestaurantsUseCase`) and cross-references each one against a local Room table (`LikedDb`/`LikedDao`) to show its liked/unliked status.
- Users can like/unlike a restaurant; the state is persisted locally and merged back into the list on next load.
- A detail screen (`GetRestaurantDetailUseCase`) shows more info per restaurant.

### Business (Yelp "Pizza & Beer")
- `SearchPizzaAndBeerUseCase` runs the Yelp `businesses/search` query for pizza and for beer at the same time and combines the results. If only one search fails, the other is still shown and the failed category is reported in `failedCategories`. The use case fails only if both searches fail.
- `BuildBusinessSectionsUseCase` groups the results into sections by category, filtered by `BusinessFilter` (All / Pizza / Beer) and the search query. It removes duplicates and sorts each section by name.
- The address header lets the user use the device's current location (`GetCurrentAddressUseCase` → `LocationAddressProvider`) or type an address in `AddressDialog`. The default address is `1000 Montgomery Street, San Francisco, CA`.
- Supports pull-to-refresh and retry. Tapping a business opens a detail screen (`GetBusinessDetailUseCase`, Yelp `businesses/{id}`).
- The list screen follows a state/action/event (MVI-style) contract: `BusinessListState`, `BusinessListAction`, `BusinessListEvent` consumed via `ObserveAsEvents`.

#### Likes
Users can like or unlike a business from the list (heart on each row) or from the detail screen (heart in the top bar). Both screens always show the same status, including after going back from the detail screen, and likes are kept across app restarts.

- **One source of truth.** `BusinessListLocalRepository` (`@Singleton`) holds the liked ids in a `StateFlow<Set<String>>` and saves them to `SharedPreferences`.
- **ViewModels only talk to use cases.** Neither ViewModel touches the store; three use cases do:

  | Use case | What it does |
  | --- | --- |
  | `ToggleBusinessLikeUseCase` | Toggles one business, emits the new liked state once, then completes. |
  | `ObserveLikedBusinessIdsUseCase` | Long-lived stream of the liked ids: the current set, then every change from any screen. |
  | `GetBusinessDetailUseCase` | Fetches the detail once and combines it with that business's liked status, so a toggle re-emits the detail with the new `isLiked` without another network call. |

- **List.** `BusinessesViewModel` combines the search results, filter, debounced query and `ObserveLikedBusinessIdsUseCase` into `BuildBusinessSectionsInput`. `BuildBusinessSectionsUseCase` is a pure function that marks each `BusinessUi` as `LIKED`/`UNLIKED` from `likedBusinessIds`. A like click only calls `ToggleBusinessLikeUseCase` (failures show a snackbar); the new status arrives through the observed stream.
- **Detail.** `BusinessDetailViewModel` keeps one `GetBusinessDetailUseCase` collection running. A like click only calls `ToggleBusinessLikeUseCase`, and the running collection emits the updated detail.
- **Why going back works.** The list ViewModel stays alive while the detail screen is open, and its sections flow is subscribed to the same store. A toggle on the detail screen rebuilds the list's sections straight away, so the list is already correct when the user goes back.
- **Accessibility.** `LikeToggleButton` is an `IconToggleButton` with the content description "Like"; its on/off state tells TalkBack whether the business is liked.

### Assistant (in-app chat + AppFunctions)

A floating chat button sits at the bottom end of every screen, just above the bottom navigation bar. It opens a chat box where you type what you want in your own words. The assistant works out which function you mean and with which values, opens the right section, and does it.

| Section | Things you can say                                                                                                                                                                                                                                                                                                                                                                          |
| --- |---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Anywhere | "open business", "take me to door dash", "go to the countries page", "go back", "help", "what can you do?"                                                                                                                                                                                                                                                                                  |
| Countries | "find countries starting with ca", "search china" (on Countries), "clear the search", "open Canada", "tell me about the country China"                                                                                                                                                                                                                                                      |
| Business | "help me look for business starting with ab", "find businesses named Tony's", "show only beer places", "filter by breweries", "change the address to 1 Market St", "find business at location 1 Market St with ab", "find business of pizza at location 500 Howard Street", "use my current location", "refresh", "open Tony's Pizza", "like golden boy", "remove zero zero from favorites" |
| DoorDash | "reload restaurants", "open restaurant Chipotle", "like Chipotle" (on DoorDash)                                                                                                                                                                                                                                                                                                             |

Typos ("opne buisness", "serach contries startng with ger") and compound requests ("open business then show only beer") work. When a sentence fits two functions equally, for example "like Tony's" on Countries (a business or a restaurant?), the assistant asks with chips. When a value is missing ("search businesses"), it asks for it, and the next message answers. Messages, the open state and a pending question survive process death.

**How it understands you.** `FtsIntentResolver` is an on-device, full-text-search style resolver with no LLM and no network. It is deterministic, so it is unit-tested sentence by sentence.
1. **Analyze**: normalize text, merge phrases ("near me", "door dash", "what can you do"), fix typos against the known vocabulary (Damerau-Levenshtein; four-letter words only for swapped letters so names like "bank" stay), map synonyms ("show"/"take me to" → open, "places"/"yelp" → business) and stem.
2. **Rank** every function with BM25 over its example phrases (one document per example, weighted by how much of the example the sentence covers).
3. **Adjust**:
   - boost the feature the sentence names and penalize the others;
   - with no feature named, boost the current screen, so "search ab" searches countries on Countries and businesses on Business;
   - reward functions whose required parameters were all found, plus a little per optional value found, so the function that takes more of the request wins;
   - penalize words a function can't explain, especially unknown words, which are usually names, unless the function takes them as a value.
   - penalize a value that swallows another kind of value's cue (a search text "ab at 1 Market St", an address "Union Square with ab"), so a function that takes the parts separately wins.
4. **Extract values** (`SlotExtractor`): quoted text, then words after a cue ("starting with", "named", "address to …"), then whatever is left after trimming intent words. A function with several text values reads each from its cue up to the next value's cue, so "find pizza at location 1 Market St with ab" gives the address, the name text and the category; weak cues ("of", "for") don't split, so "near Bank of America" stays one address. Values keep your spelling ("Tony's").
5. **Decide**: run it, ask "did you mean", ask for a missing value, or show help.

**How it runs.** Each feature contributes an `AssistantSkill` (function ids, example phrases, typed parameters) to a Hilt `@IntoSet` set. `AssistantActionExecutor` validates and normalizes the arguments, then runs app-wide functions (open a section, back, help) itself. For a feature function it calls `AssistantCommandBus.dispatch`: the app shell opens that feature's first screen, and the command waits on the bus until the feature's list ViewModel takes it. The waiting is what makes it work even when that screen didn't exist yet. The ViewModel runs the command through its existing actions, waits for its list to load when it needs to find something by name (`FuzzyMatcher`), and reports an `AssistantOutcome` with a localized message ("Opening Tony's Pizza Napoletana.", "I couldn't find a business named "x". Did you mean …?"). Liking only toggles when the status differs, so "like X" twice keeps X liked. "Find business … at location …" moves Business to that address (reloading only if it changed), applies the category and name text, waits for the list and replies with the count and the first five matches, using the screen's own filtering.

**Adding a function**:
1. Add its id, parameters and a `…Request` case to the feature's API contract (`toCommand`/`from`).
2. Add an `AssistantFunctionSpec` to the feature's skill (4+ example phrases, `{param}` placeholders, using the contract's ids).
3. Handle the request in the list ViewModel.
4. To expose it to agents, add an `@AppFunctionDeclaration` built from the typed request.
5. Add sentences to `AssistantGoldenTest`.

**AppFunctions.** `BaseAssistantAppFunctionService` (`feature-assistant`) is an `@AppFunctionServiceEntryPoint`. The KSP compiler generates `AssistantAppFunctionService` and `assets/assistant_app_function_service.xml` from it in the library module. The service entry and `res/xml/app_metadata.xml` come from the library's manifest and merge into the app. It exposes one KDoc-described `@AppFunctionDeclaration` per function, in two kinds:
- **Actions**: `openFeature`, `searchCountries`, `openCountry`, `searchBusinesses`, `filterBusinesses`, `setBusinessAddress`, `findBusinessesAt(address, query, category)`, `openBusiness`, `setBusinessLiked`, `openRestaurant`, `setRestaurantLiked`, `refresh`, and `handleAssistantRequest(text)`, which runs a request in the user's own words.
  - They are built from the features' typed API requests and go through `AssistantAppFunctions` and the same executor as the chat, so both paths behave the same.
- **Data**: `findBusinesses(query, category)`, `findCountries(query)` and `findRestaurants(query)` return structured results (`BusinessSearchInfo`, `CountrySearchInfo`, `RestaurantSearchInfo`).
  - They read the features' API queries, so they **work with the app closed**.
  - Business queries share state with the screen through `BusinessListLocalRepository`. `SearchPizzaAndBeerUseCase` records the address it searches and saves each result under that address; queries reuse it (or search on a miss), so an agent sees what the user sees. ViewModels only reach the repository through use cases.
  - Countries are loaded once and kept in memory. Restaurants are fetched each time so like statuses are fresh.
  - The AppFunction result types mirror the API summaries but live in `feature-assistant`, so the API modules don't depend on the AppFunctions library.

Failures map to `AppFunctionInvalidArgumentException`, `AppFunctionElementNotFoundException` or `AppFunctionAppUnknownException`.
- System agents can call these functions on **Android 16 (API 36)+** only. The in-app chat works on every supported version (minSdk 24).
- Action functions act on the visible UI, so the app should be open. A call made while it isn't waits on the bus until the app is next opened, and the call itself times out.
- Try it on an API 36+ device with the app open:
  ```
  adb shell cmd app_function list-app-functions --package com.example.myapplication
  adb shell "cmd app_function execute-app-function --package com.example.myapplication --function 'com.example.feature.assistant.appfunctions.BaseAssistantAppFunctionService#searchBusinesses' --parameters '{\"query\": \"ab\"}'"
  # Data, works with the app closed:
  adb shell "cmd app_function execute-app-function --package com.example.myapplication --function 'com.example.feature.assistant.appfunctions.BaseAssistantAppFunctionService#findCountries' --parameters '{\"query\": \"ca\"}'"
  ```

## Architecture

- **Pattern**: Country and DoorDash use MVVM: Composable screens observe `StateFlow<UIState<T>>` from Hilt `ViewModel`s, user actions call ViewModel functions, and use cases talk to repositories. Business uses an MVI-style state/action/event contract on the same foundations.
- **DI**: [Hilt](https://dagger.dev/hilt/), with a module per feature (`CountryModule`, `DoordashModule`, `BusinessModule`), `LocationModule` in `core:location`, and app-level providers in `AppModule`.
- **Navigation**: [Navigation 3](https://developer.android.com/guide/navigation/navigation-3) with type-safe, `@Serializable` route keys and a custom `Navigator`/`NavigationState` layer in `core:presentation` for a shared bottom-nav + top-app-bar shell.
- **Networking**: Retrofit + OkHttp + Gson, with a custom call adapter (`FlowErrorHandlingCallAdapterFactory`) so repositories return `Flow<T>` and errors surface as typed `RetrofitException`s. The Business feature adds an `AuthInterceptor` that sends the Yelp API key as a `Bearer` token.
- **Errors**: typed `Result<T, E : Error>` / `DataError` in `core:domain` for non-network failures such as location lookup. To fail a `flow {}` with a domain error, throw `ErrorExcept(error)`; `FlowUseCase` unwraps it so the `Failed` output carries the original `Error`. Exceptions that already implement `Error` (e.g. `RetrofitException`) pass through unchanged.
- **Location**: Play Services Fused Location Provider + `Geocoder` (`core:location`). Runtime permission is requested with `rememberLocationPermissionRequester` (`core:presentation`).
- **Persistence**: Room (`MyAppDatabase` in `app`, feature-owned DAOs like `LikedDao`) for local state such as liked restaurants. Liked businesses are a small id set, kept in `SharedPreferences` (provided by `PreferenceModule` in `core:shared-lib`) through `BusinessListLocalRepository`.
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

Define them in a local, git-ignored `secrets.properties` (or `local.properties`) at the project root:

```properties
COUNTRY_SERVER_ENDPOINT=https://your-country-api.example.com/
DOORDASH_SERVER_ENDPOINT=https://your-doordash-api.example.com/
YELP_SERVER_ENDPOINT=https://api.yelp.com/v3/
YELP_API_TOKEN=your-yelp-fusion-api-key
```

`YELP_API_TOKEN` is a real credential - never hardcode it in source, only in the git-ignored properties file.

### Permissions

The app declares `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_COARSE_LOCATION`, and `ACCESS_FINE_LOCATION`. Location is requested at runtime only when the user chooses "use my location" in the Business feature; if it is denied, a message is shown and the user can still type an address instead.

## Tech stack

| Area | Library | Version |
| --- | --- | --- |
| Language | Kotlin | 2.4.21 |
| Build | Android Gradle Plugin / Gradle / KSP | 9.5.2 / 9.9.2 / 2.3.14 |
| Assistant | Jetpack AppFunctions | 1.0.0 |
| UI | Jetpack Compose (BOM) + Material 3 | 2025.12.01 |
| Navigation | Navigation 3 | 1.0.0 |
| DI | Hilt | 2.60.1 |
| Persistence | Room | 2.7.2 |
| Networking | Retrofit / OkHttp | 3.0.0 / 4.12.0 |
| Images | Coil | 3.4.0 |
| Async | Kotlin Coroutines (+ Play Services) | 1.11.0 |
| Location | Play Services Location | 21.4.0 |
| Serialization | Kotlinx Serialization | 1.9.0 |
| Testing | JUnit 4, kotlinx-coroutines-test, Turbine | 4.13.2 / 1.11.0 / 1.2.0 |
| UI testing | Robolectric, Compose UI Test, Espresso | 4.16 / BOM / 3.7.0 |

## Requirements

- Android Studio with AGP 9.5 support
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

### Unit test approach

- **No mocking library.** Tests use small hand-written fakes at the module boundary: fake Retrofit API interfaces (`FakeBusinessApi`, `FakeCountryApis`, `FakeDoorDashAPIs`), an in-memory `FakeLikedDao`, `FakeBusinessRepository`, `FakeLocationAddressProvider`, and an in-memory `FakeSharedPreferences` (with a `fakeBusinessLocalRepository()` helper) so the real `BusinessListLocalRepository` runs in plain JVM tests. Real repositories, use cases and ViewModels run on top of them.
- **Likes across screens.** Business tests build the list and detail ViewModels (or their use cases) on one shared `BusinessListLocalRepository`, the way the app's singleton links them. Toggling from one side and checking the other covers the list ↔ detail sync without navigation.
- **Coroutines.** Each feature module has a `MainDispatcherRule` (in its `TestFixtures.kt`) that swaps `Dispatchers.Main` for an `UnconfinedTestDispatcher`. `runTest` shares its scheduler, so debounced search can be tested with `advanceTimeBy`.
- **ViewModels.** `uiState` uses `stateIn(WhileSubscribed)`, so tests keep a collector running in `backgroundScope`. One-off events/channels are checked with Turbine. Where production code hops to `Dispatchers.IO` (Country and DoorDash repositories/ViewModels), tests wait with `uiState.first { … }` instead of reading `value`.
- **Android stubs.** The library and application convention plugins set `testOptions.unitTests.isReturnDefaultValues = true`, so `android.util.Log` calls are no-ops on the JVM.

### UI test approach

- **Robolectric + Compose UI Test.** Screen and component tests use `createComposeRule()` with `@RunWith(AndroidJUnit4::class)`, so they run on the JVM inside `testDebugUnitTest` and need no emulator. They run against SDK 35 (`src/test/resources/robolectric.properties`). The `myapp.android.compose` convention plugin sets `unitTests.isIncludeAndroidResources = true` so real string resources resolve, and adds `ui-test-manifest` as a `debugImplementation` so the test activity is in the manifest.
- **Stateless screens are tested directly.** `BusinessListScreen` and `AddressDialog` get a `BusinessListState` and record the `BusinessListAction`s they send. Screens that take a ViewModel (`CountriesScreen`, `RestaurantScreen`, `BusinessDetailScreen`) get the real ViewModel built on the same fakes as the unit tests. Where the ViewModel hops to `Dispatchers.IO`, tests wait with `composeRule.waitUntil { … }`.
- **Test tags.** The business screens use named tags from `BusinessTestTags` (address header, search field, filter chips, section headers, list, dialogs, `businessItem(id)` rows, `likeButton(id)` on each row, and `DETAIL_LIKE_BUTTON`). Like buttons are checked with `assertIsOn()`/`assertIsOff()`. The list is lazy, so tests scroll a row into view with `performScrollToNode` before checking its like button. Other screens are found by visible text and content descriptions.
- **Component tests on a device.** `BusinessLikeInstrumentedTest` (`feature-business/src/androidTest`) renders `LikeToggleButton` and `BusinessList` on a real device with `createComposeRule()`. It needs no network or Hilt: like clicks flip a local set of liked ids, the same way the ViewModel rebuilds sections.
- **End-to-end on a device.** `MainActivityNavigationTest` launches the real `MainActivity` (real Hilt graph and backends) with `createAndroidComposeRule`. It drives the bottom navigation and uses `Espresso.pressBack()` for the system back button. It checks navigation only, never list data, so it doesn't depend on what the APIs return. Bottom-nav tabs are matched by label (`hasText(title) and isSelectable()`), because Material 3 clears the icon's content description when a label is shown.
- **Assistant.**
  - `AssistantGoldenTest` (`app`, JVM) runs the real resolver over the real catalog (every feature's skill). It holds about 80 sentences, each with a screen and an expected function and values. A batch of held-out sentences was added after tuning to check the resolver generalizes.
  - Feature handlers are tested by dispatching commands on a real `AssistantCommandBus` to the real ViewModels and checking state, events and reported outcomes.
  - `:feature-assistant` tests use a small `TestSkill` catalog and a `fakeFeature` helper that answers on the bus like a feature ViewModel.
  - `AssistantChatNavigationTest` drives the real app's chat on a device.
- **End-to-end likes.** `BusinessLikeSyncTest` runs the real app against the live Yelp API. It uses whichever business is listed first and its current like status (likes persist between runs): it toggles the like on the detail screen, presses back and checks the list, toggles again on the list and checks the detail, which also restores the original status. It is skipped with `assumeTrue` if the list can't load (no network or API key).

### Coverage

| Module | What's tested |
| --- | --- |
| `core:shared-lib` | `FlowUseCase` (progress/success, input validation, error wrapping, `ErrorExcept` unwrapping, `errorResult` fallback), `Utils`. **Assistant:** `AssistantCommandBus` (opens the feature at its root, pending command delivered once, only to its feature, one collector per command, newer command supersedes, stale consume, outcomes), `TextNormalizer`, `LightStemmer`, `EditDistance`, `FuzzyMatcher` (exact > prefix > fuzzy, secondary keys, typos, alternatives, no match) |
| `feature-assistant` | `Bm25Index` (idf, coverage, best document per key), `TextAnalyzer` (synonyms, typo fixing that leaves names alone, phrases, raw spans), `SlotExtractor` (cues, cue after a value word, remainder, quotes, choices, addresses need a cue, several values by cue in any order, weak cues inside a value, swallowed cues counted), `AssistantArgumentValidator`, `FtsIntentResolver` (values, open-section phrasings, context tie-break, ask then fill, choice answers, chosen function, clarify, unrecognized, request vs. answer), `AssistantCatalog` (duplicate ids rejected), `AssistantActionExecutor` (global functions, feature hand-off and answer, feature appearing later, timeout, validation), `AssistantEngine` (replies, compound requests in order and stopping at failure, follow-up answers, new request replaces a question, clarify then choose, help), `AssistantViewModel` (greeting, open/close, send, blank input, follow-up, chips, process death). **UI:** chat opens/closes, send enabled only with text, message and reply shown, IME send and starter chips |
| `core:network` | `FlowErrorHandlingCallAdapterFactory` (body and `Response` adapters; HTTP, network, empty-body and unexpected failures, using a fake `Call`), `RetrofitException` |
| `core:presentation` | `Error.toUiError()` mapping, `Navigator`/`NavigationState` (tab switching, detail push/pop, back to start, per-tab stacks, `resetAtFront` keeps the existing root entry, `stacksInUse` order). **UI:** `ErrorView` retry, `UIStatefulContent` slots, `SearchBar` typing/clear, `AppTopBar` back button, `AppNavigationBar` (only `selectedKey` highlighted, highlight follows key changes, clicks report key) |
| `feature-business` | `BusinessRepositoryImp` DTO mapping, `SearchPizzaAndBeerUseCase` (partial and total failure; records the address, saves partial results under their own address, saves nothing on total failure, overlapping searches don't mix addresses), `BuildBusinessSectionsUseCase`, `GetCurrentAddressUseCase`, `GetBusinessDetailUseCase`, UI mappers, `BusinessesViewModel` (loading, filter, debounced search, address dialog, location permission, location errors shown as localized messages, refresh/retry, saved state, resubscribing doesn't reload, like click, like toggled on another screen updates the list, saved likes shown on first load), `BusinessDetailViewModel` (load, error, retry, like toggles without refetching). **Local repository and likes:** `BusinessListLocalRepository` (default address, results only for their own address, only the latest kept, address in memory only; toggle result, per-id toggling, saved and restored through preferences, clear, observers get every change), `ToggleBusinessLikeUseCase` (emits once and completes), `ObserveLikedBusinessIdsUseCase` (current ids then every change, shared across use case instances), `GetBusinessDetailUseCase` (re-emits on like change without refetching, ignores other ids), `BuildBusinessSectionsUseCase` (liked ids mark businesses). **UI:** `BusinessesScreen` (real ViewModel: partial-failure snackbar shows the resource text, screen modifier applied only to the root, like button toggles, like from another screen shown in the list), `BusinessListScreen` (loading/error/success, sections, selection, filter chips, search, address header, source dialog, like buttons reflect status, like click sends the action without opening the detail, like follows state changes), `AddressDialog` (prefill, confirm, blank disables search, cancel), `BusinessDetailScreen` (detail, Yes/No and day-name rows, hours, special hours, back, error + retry, like toggles on every tap, saved like shown) |
| `feature-business` (instrumented) | `BusinessLikeInstrumentedTest`: `LikeToggleButton` is clickable, described as "Like" and toggles on/off; list like toggles only that business, doesn't open the detail, works for rows further down, shows likes changed elsewhere; tapping a row opens the detail |
| `feature-country` | `GetCountriesUseCase` grouping, `SearchCountriesUseCase`, flag emoji mapper, `CountriesViewModel` (load, error, restore, search, clear, toggle, selection), `CountryDetailViewModel`. **UI:** `CountriesScreen` (letter headers, search toggle and filtering, selection, error + retry) |
| `feature-doordash` | `LikeStatusTypeConverter`, `DoordashDbRepository`, nearby/detail/like use cases (like emits the new status, overlapping detail requests don't mix up liked statuses), `RestaurantListsViewModel` (starts in `Loading`, load, error, liking updates only that row, emission order), `RestaurantDetailViewModel` (load, restore from saved state, error + retry, emission order). **UI:** `RestaurantScreen` (list, selection, error + retry, like button toggles on every tap), `RestaurantDetailScreen` (load, restore without refetch, error + retry) |
| Feature assistant handlers | **Business:** search (sets query, resets filter), find at an address (moves there, applies category and name, lists matches; no reload for the address already shown; at most five names; nothing matched; load failure), command sent before the screen exists, address, current location, open by loose name once loaded, not found with suggestions, like only when status differs, list load failure, refresh. **Countries:** search opens the bar with the query, clear, open by name/code/capital with typos, not found. **DoorDash:** open by loose name, like/unlike only when status differs, not found, refresh. Each skill: unique ids, 4+ examples, valid placeholders, command → request mapping |
| `app` (JVM) | `AssistantGoldenTest` (about 80 sentences across all functions, screens, typos, synonyms, quotes, compound requests; asks for missing values; clarifies ambiguity; gives up on gibberish; every function reachable from its own example), `AssistantAppFunctionsTest` (synonyms, localized replies, every function reaches its feature with normalized arguments, failure statuses, `handleRequest`). Action functions stay here because only `:app` has every feature skill |
| Feature API modules | `BusinessRequest`, `CountryRequest`, `DoordashRequest`: every request survives `toCommand()` → `from()`, commands use the contract names, find writes the query only when given and defaults to all, incomplete or foreign commands are rejected, a missing `liked` means like |
| Feature queries | `BusinessQueriesImpl`: loads for the current address on a miss and then reuses the cache, filters by name and category, reports likes, follows the screen address, fails only when nothing loads, the screen fills the cache so queries don't fetch again. `CountryQueriesImpl`: matches name, code or capital, loads once, a failed load is retried. `RestaurantQueriesImpl`: searches at the screen location, filters and sorts, reports fresh like statuses, load failure |
| `feature-assistant` (AppFunctions and navigation) | `AssistantAppFunctionsDataTest`: data functions pass query and category, return mapped results, never open a screen, reject unknown categories, report load failures. `AppDestinationNavKeysTest`: destination ↔ tab mapping |
| `app` (instrumented) | `AssistantChatNavigationTest`: the button is on every tab, "open business" and "take me to the restaurants" switch tabs, "help me look for business starting with ab" from Countries opens Business with "ab" in the search field, a country search from Business opens the Countries search bar with the query. `MainActivityNavigationTest`: app launches on Countries with all three tabs, bottom nav switches screens, system back returns to Countries, the highlighted tab follows the current screen. `BusinessLikeSyncTest`: a like toggled on the detail screen is shown in the list after going back, and a like toggled on the list is shown in the detail |

`core:domain` and `core:location` contain only the template example tests. `FusedLocationAddressProvider` and the Room database (`MyAppDatabase`) are not tested yet. They would need instrumented tests or Robolectric with real Play Services and SQLite.
