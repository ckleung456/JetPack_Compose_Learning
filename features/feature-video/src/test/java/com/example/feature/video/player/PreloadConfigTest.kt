package com.example.feature.video.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PreloadConfigTest {
    @Test
    fun `pool keeps previous, current and next by default`() {
        val config = PreloadConfig()
        assertEquals(3, config.poolSize)
        assertEquals(1, config.poolBehind)
        assertEquals(1, config.poolAhead)
        assertEquals(-1..3, config.windowOffsets)
    }

    @Test
    fun `a bigger pool looks further ahead, a pool of one only holds the current item`() {
        assertEquals(2, PreloadConfig(poolSize = 4).poolAhead)
        assertEquals(0, PreloadConfig(poolSize = 1).poolBehind)
        assertEquals(0, PreloadConfig(poolSize = 1).poolAhead)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects an empty pool`() {
        PreloadConfig(poolSize = 0)
    }
}
