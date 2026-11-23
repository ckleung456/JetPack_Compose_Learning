# Videos (TikTok-style feed)

[← Back to README](../../README.md)

A full-screen, vertically swiping feed (`VerticalPager`) of short videos played with ExoPlayer. The clips come from a fake remote API, so the feed works without a backend.

- **Data.** `FakeVideoRemoteDataSource` pretends to be a feed API: it waits 0.6–1.5 s per call and pages through a stable 60-item catalog built from public sample MP4 and HLS clips (Media3's short-form demo clips, test-videos.co.uk, MDN and public HLS test streams). `FakeApiConfig` sets the delay, the length, a `failureRate` to exercise retries, and `reportsTotal`:
  - **off (default)**, like most cursor-based feed APIs: the list grows a page at a time;
  - **on**: the list knows its length up front and shows placeholders for videos not loaded yet.
- **Paging.** `VideoPagingSource` is offset-keyed and reports the items before each page, so the feed can reopen at a restored index. `VideoRepositoryImpl` builds the `Pager` from `FeedConfig` (10 per page, the next page requested 3 videos before the end).
- **Load more.** The pager has one extra page after the last loaded video. It shows *Loading more videos…* while the next page loads, *Retry* if it failed (it also retries once by itself when you land there), or *You're all caught up.* at the end. Nothing plays on that page. When the page arrives you're on its first video, which plays.
- **Use cases.** `GetVideoFeedUseCase` (PagingData), `ObserveVideoSettingsUseCase`, `SetAutoplayUseCase` and `SetPlaybackEngineUseCase`, one class per file. All but the feed are `FlowUseCase`s; the feed isn't, since `PagingData` carries its own load states.
- **Settings.** `VideoSettingsRepository` saves autoplay and the engine in their own DataStore (`video_settings`). If they can't be read, the feed uses the defaults (autoplay on, PreloadManager) and says so.
- **Autoplay.** One saved setting, changed from the toolbar chip, the settings sheet or the assistant. Turning it on starts the current video; turning it off from the chip leaves a playing video alone; turning it off through the assistant also pauses it. A video waits until the saved setting is read, so it never starts on a stale default.
- **Two playback engines**, chosen in the settings sheet (default PreloadManager). Both implement `VideoPlaybackEngine`, so the ViewModel doesn't care which is active:

  | | Media3 `DefaultPreloadManager` | Player pool |
  | --- | --- | --- |
  | Players | 1 | 3 (previous, current, next), reused by slot |
  | Preloading | Buffers the next 3 videos and the previous one (`DistanceTargetStatusControl`: more for nearer items) | Each neighbour is prepared and paused on its own player |
  | While swiping | Neighbours show a black frame until they become current | Neighbours show a live first frame |
  | Cost | Light on memory and decoders | 3 decoders and buffers; the players share one playback thread |

  Both share a 200 MB `SimpleCache` (so switching is quick and swiping back doesn't download again), a load-error policy with extra retries, and loop the current video. Window and buffer sizes are in `PreloadConfig`.
- **Ownership.** `VideoFeedViewModel` owns the active engine, so rotation keeps playing. Switching engines carries the current video and position over. The index and position are saved in `SavedStateHandle`, so the feed reopens where it was after process death. Playback pauses when the app goes to the background or another tab is shown, and the screen stays on while a video plays.
- **Orientation.** Landscape shows the current video fullscreen (`FullscreenEffect`): system bars, bottom tabs, the chat button and overlays are hidden and swiping is off.
- **Connectivity.** An offline banner shows while there's no connection (`NetworkMonitor`). When it comes back, a failed video and failed page loads are retried.
