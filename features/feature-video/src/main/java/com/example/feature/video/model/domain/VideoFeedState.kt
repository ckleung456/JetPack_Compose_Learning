package com.example.feature.video.model.domain

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf

/**
 * @param currentIndex the page the feed is settled on.
 * @param isPlaying whether the current video should play (autoplay, or the user tapped play). The engine still
 *   pauses while the screen is in the background.
 * @param settingsLoaded `false` until saved settings are read, so autoplay never starts on a stale default.
 * @param playbackStates per-index state from the active engine (buffering, ready, error).
 * @param windowBehind how many items behind the current one the screen reports to the engine.
 * @param windowAhead how many items ahead of the current one the screen reports to the engine.
 */
@Immutable
data class VideoFeedState(
    val currentIndex: Int = 0,
    val isPlaying: Boolean = false,
    val autoplayEnabled: Boolean = VideoSettings().autoplay,
    val engineType: PlaybackEngineType = VideoSettings().engine,
    val settingsLoaded: Boolean = false,
    val playbackStates: ImmutableMap<Int, ItemPlaybackState> = persistentMapOf(),
    val showSettings: Boolean = false,
    val isOnline: Boolean = true,
    val windowBehind: Int = 1,
    val windowAhead: Int = 3,
)

sealed interface VideoFeedAction {
    /**
     * The pager settled on [index] (or the loaded items around it changed). [window] holds the loaded videos
     * around it, by index.
     */
    data class PageSettled(val index: Int, val window: Map<Int, Video>) : VideoFeedAction
    /**
     * The pager settled on the load-more page after the last loaded video. Nothing plays there; the next page loads
     * and, once it arrives, the pager is on its first video, which settles as a normal page.
     */
    data object LoadMoreSettled : VideoFeedAction
    data object TogglePlayPause : VideoFeedAction
    data object ToggleAutoplay : VideoFeedAction
    data class SetAutoplay(val enabled: Boolean) : VideoFeedAction
    data class SelectEngine(val type: PlaybackEngineType) : VideoFeedAction
    data object OpenSettings : VideoFeedAction
    data object CloseSettings : VideoFeedAction
    data class Retry(val index: Int) : VideoFeedAction
    /** The screen became visible (lifecycle STARTED and on screen). */
    data object ScreenStarted : VideoFeedAction
    /** The screen went to the background or left the screen. */
    data object ScreenStopped : VideoFeedAction
}

sealed interface VideoFeedEvent {
    data class ShowMessage(@StringRes val messageId: Int) : VideoFeedEvent
    /** The connection came back: retry failed page loads. */
    data object RetryFeed : VideoFeedEvent
}
