package com.example.feature.video.player

import com.example.feature.video.player.preload.DistanceTargetStatusControl
import com.example.feature.video.player.preload.PreloadTarget
import org.junit.Assert.assertEquals
import org.junit.Test

class DistanceTargetStatusControlTest {
    private val config = PreloadConfig(behind = 1, ahead = 3, nearPreloadMillis = 5_000, farPreloadMillis = 2_000)

    @Test
    fun `preloads the next three and the previous one, nearer ones further`() {
        assertEquals(PreloadTarget.None, DistanceTargetStatusControl.targetFor(0, config))
        assertEquals(PreloadTarget.Loaded(5_000), DistanceTargetStatusControl.targetFor(1, config))
        assertEquals(PreloadTarget.Loaded(2_000), DistanceTargetStatusControl.targetFor(2, config))
        assertEquals(PreloadTarget.Loaded(2_000), DistanceTargetStatusControl.targetFor(3, config))
        assertEquals(PreloadTarget.None, DistanceTargetStatusControl.targetFor(4, config))
        assertEquals(PreloadTarget.Loaded(5_000), DistanceTargetStatusControl.targetFor(-1, config))
        assertEquals(PreloadTarget.None, DistanceTargetStatusControl.targetFor(-2, config))
    }

    @Test
    fun `asks the current index every time, so ranking follows the user`() {
        var current = 0
        val control = DistanceTargetStatusControl(config) { current }
        assertEquals(5_000L, control.getTargetPreloadStatus(1).durationMs)
        current = 1
        assertEquals(androidx.media3.exoplayer.source.preload.DefaultPreloadManager.PreloadStatus.PRELOAD_STATUS_NOT_PRELOADED, control.getTargetPreloadStatus(1))
    }
}
