package com.example.feature.video.player

import androidx.media3.common.Player
import com.example.feature.video.model.domain.ItemPlaybackState
import com.example.feature.video.model.domain.PlaybackEngineType
import com.example.feature.video.model.domain.Video
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.coroutines.flow.StateFlow

/**
 * Plays the current feed item and preloads its neighbours. The ViewModel owns one engine at a time (so playback
 * survives rotation) and talks only to this interface, so engines can be swapped at runtime and faked in tests.
 *
 * All calls must happen on the main thread, where the engine's players were created.
 */
interface VideoPlaybackEngine {
    val type: PlaybackEngineType

    /** Playback state per feed index, for the items this engine currently holds. */
    val playbackStates: StateFlow<ImmutableMap<Int, ItemPlaybackState>>

    /** The player each feed index should render. Pages without one show their thumbnail. */
    val players: StateFlow<ImmutableMap<Int, Player>>

    /**
     * Makes [current] the playing item and preloads the others in [items] that fall in this engine's window.
     * The current item is left paused; call [play] to start it.
     */
    fun updateWindow(current: Int, items: Map<Int, Video>)

    fun play()
    fun pause()

    /** Retries a failed item. */
    fun retry(index: Int)

    /** Position of the current item, in milliseconds. */
    fun currentPosition(): Long

    /** Seeks the current item. */
    fun seekTo(positionMs: Long)

    /** Frees players, decoders and buffers. The engine can't be used afterwards. */
    fun release()
}

/**
 * How far ahead and behind the feed is preloaded. The same values drive both engines, so tuning needs no code change.
 *
 * @param behind items kept ready behind the current one (for swiping back).
 * @param ahead upcoming items the PreloadManager engine preloads.
 * @param nearPreloadMillis how much of the immediate neighbours (distance 1) the PreloadManager buffers.
 * @param farPreloadMillis how much of the further items (distance 2 to [ahead]) it buffers.
 * @param poolSize how many ExoPlayers the pool engine keeps: [behind] (capped) + current + the rest ahead.
 * @param retainMargin extra items kept registered beyond the window before they're released, so small swipes back
 *   and forth don't throw away preloaded data.
 */
data class PreloadConfig(
    val behind: Int = 1,
    val ahead: Int = 3,
    val nearPreloadMillis: Long = 5_000,
    val farPreloadMillis: Long = 2_000,
    val poolSize: Int = 3,
    val retainMargin: Int = 2,
) {
    init {
        require(behind >= 0 && ahead >= 0) { "behind and ahead must not be negative" }
        require(poolSize >= 1) { "poolSize must be at least 1" }
        require(nearPreloadMillis > 0 && farPreloadMillis > 0) { "Preload durations must be positive" }
        require(retainMargin >= 0) { "retainMargin must not be negative" }
    }

    /** Pool players kept behind the current one. */
    val poolBehind: Int get() = minOf(behind, poolSize - 1)

    /** Pool players kept ahead of the current one. */
    val poolAhead: Int get() = poolSize - 1 - poolBehind

    /** The widest window either engine uses, as offsets from the current index; the UI sends items in this range. */
    val windowOffsets: IntRange get() = -behind..maxOf(ahead, poolAhead)
}

/** Creates the engine for a [PlaybackEngineType]. */
fun interface PlaybackEngineFactory {
    fun create(type: PlaybackEngineType): VideoPlaybackEngine
}
