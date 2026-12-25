# Assistant (in-app chat + AppFunctions)

[← Back to README](../../README.md)

A floating chat button sits at the bottom end of every screen, just above the bottom navigation bar. It opens a chat box where you type what you want in your own words. The assistant works out which function you mean and with which values, opens the right section, and does it.

| Section | Things you can say                                                                                                                                                                                                                                                                                                                                                                          |
| --- |---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Anywhere | "open business", "take me to door dash", "go to the countries page", "open videos", "open settings", "go back", "help", "what can you do?"                                                                                                                                                                                                                                                                                  |
| Countries | "find countries starting with ca", "search china" (on Countries), "clear the search", "open Canada", "tell me about the country China"                                                                                                                                                                                                                                                      |
| Business | "help me look for business starting with ab", "find businesses named Tony's", "show only beer places", "filter by breweries", "change the address to 1 Market St", "find business at location 1 Market St with ab", "find business of pizza at location 500 Howard Street", "use my current location", "refresh", "open Tony's Pizza", "like golden boy", "remove zero zero from favorites" |
| DoorDash | "reload restaurants", "open restaurant Chipotle", "like Chipotle" (on DoorDash)                                                                                                                                                                                                                                                                                                             |
| Videos | "open videos with autoplay", "open videos without autoplay", "show the video feed without autoplay", "turn off autoplay", "autoplay on". Without a choice, "open videos" keeps the saved setting; with one, the choice is saved, so the chip, the settings sheet and the assistant always agree. "play" and "watch" mean open everywhere |
| Settings | "switch to local mode", "use server mode", "turn off server mode". Switching to local mode signs out on this device; switching to the server fails, and says so, if it can't be reached. See [Settings](settings.md). |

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
- **Actions**: `openFeature`, `searchCountries`, `openCountry`, `searchBusinesses`, `filterBusinesses`, `setBusinessAddress`, `findBusinessesAt(address, query, category)`, `openBusiness`, `setBusinessLiked`, `openRestaurant`, `setRestaurantLiked`, `openVideos(autoplay)` (`"on"`/`"off"`, blank keeps the saved setting), `setVideoAutoplay(enabled)`, `setServerMode(mode)` (`"server"`/`"local"`), `refresh`, and `handleAssistantRequest(text)`, which runs a request in the user's own words.
  - They are built from the features' typed API requests and go through `AssistantAppFunctions` and the same executor as the chat, so both paths behave the same.
- **Data**: `findBusinesses(query, category)`, `findCountries(query)` and `findRestaurants(query)` return structured results (`BusinessSearchInfo`, `CountrySearchInfo`, `RestaurantSearchInfo`).
  - They read the features' API queries, so they **work with the app closed**.
  - Business queries share state with the screen through `BusinessLocalRepository`. `SearchPizzaAndBeerUseCase` records the address it searches and saves each result under that address; queries reuse it (or search on a miss), so an agent sees what the user sees. ViewModels only reach the repository through use cases.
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
