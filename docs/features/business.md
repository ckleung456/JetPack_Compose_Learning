# Business (Yelp "Pizza & Beer")

[← Back to README](../../README.md)

- `SearchPizzaAndBeerUseCase` runs the Yelp `businesses/search` query for pizza and for beer at the same time and combines the results. If only one search fails, the other is still shown and the failed category is reported in `failedCategories`. The use case fails only if both searches fail.
- `BuildBusinessSectionsUseCase` groups the results into sections by category, filtered by `BusinessFilter` (All / Pizza / Beer) and the search query. It removes duplicates and sorts each section by name.
- The address header lets the user use the device's current location (`GetCurrentAddressUseCase` → `LocationAddressProvider`) or type an address in `AddressDialog`. The default address is `1000 Montgomery Street, San Francisco, CA`.
- Supports pull-to-refresh and retry. Tapping a business opens a detail screen (`GetBusinessDetailUseCase`, Yelp `businesses/{id}`).
- The list screen follows a state/action/event (MVI-style) contract: `BusinessListState`, `BusinessListAction`, `BusinessListEvent` consumed via `ObserveAsEvents`.

## Likes
Users can like or unlike a business from the list (heart on each row) or from the detail screen (heart in the top bar). Both screens always show the same status, including after going back from the detail screen, and likes are kept across app restarts.

- **One source of truth.** `BusinessLocalRepository` (`@Singleton`) keeps the liked ids in the app's `DataStore<Preferences>` and exposes them as `Flow<Set<String>>` (an unreadable file reads as no likes; repeats are skipped). `toggleBusinessLiked` and `clear` are suspend functions that write through `DataStore.edit`. Likes saved by older builds in `SharedPreferences` are not migrated.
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
