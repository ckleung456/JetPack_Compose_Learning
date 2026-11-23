package com.example.feature.video.player.preload

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager
import androidx.media3.exoplayer.source.preload.TargetPreloadStatusControl
import com.example.feature.video.player.PreloadConfig
import kotlin.math.abs

/** How much of an item to preload. */
sealed interface PreloadTarget {
    /** Nothing: the current item (the player loads it) or an item outside the window. */
    data object None : PreloadTarget

    /** Prepare the source, select tracks and buffer the first [durationMs] of media. */
    data class Loaded(val durationMs: Long) : PreloadTarget
}

/**
 * Tells Media3's `DefaultPreloadManager` how far to preload each item, from its distance to the current item. The
 * ranking data is the item's feed index.
 *
 * - distance 1 (either side, within [PreloadConfig.behind]): [PreloadConfig.nearPreloadMillis] of media;
 * - distance 2 to [PreloadConfig.ahead] ahead (or [PreloadConfig.behind] behind): [PreloadConfig.farPreloadMillis];
 * - anything else: nothing.
 */
@OptIn(UnstableApi::class)
class DistanceTargetStatusControl(
    private val config: PreloadConfig,
    private val currentIndex: () -> Int,
) : TargetPreloadStatusControl<Int, DefaultPreloadManager.PreloadStatus> {

    override fun getTargetPreloadStatus(rankingData: Int): DefaultPreloadManager.PreloadStatus =
        when (val target = targetFor(rankingData - currentIndex(), config)) {
            PreloadTarget.None -> DefaultPreloadManager.PreloadStatus.PRELOAD_STATUS_NOT_PRELOADED
            is PreloadTarget.Loaded -> DefaultPreloadManager.PreloadStatus.specifiedRangeLoaded(target.durationMs)
        }

    companion object {
        /** The preload target for an item [distance] items from the current one (negative = behind). */
        fun targetFor(distance: Int, config: PreloadConfig): PreloadTarget {
            val inWindow = distance != 0 && if (distance > 0) distance <= config.ahead else -distance <= config.behind
            return when {
                !inWindow -> PreloadTarget.None
                abs(distance) == 1 -> PreloadTarget.Loaded(config.nearPreloadMillis)
                else -> PreloadTarget.Loaded(config.farPreloadMillis)
            }
        }
    }
}
