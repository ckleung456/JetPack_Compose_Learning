package com.example.feature.video.player

import com.example.feature.video.player.pool.PoolWindowCalculator
import org.junit.Assert.assertEquals
import org.junit.Test

class PoolWindowCalculatorTest {
    @Test
    fun `window is current first, then next, then previous, limited to loaded items`() {
        assertEquals(listOf(5, 6, 4), PoolWindowCalculator.window(5, behind = 1, ahead = 1, available = (0..10).toSet()))
        assertEquals(listOf(0, 1), PoolWindowCalculator.window(0, behind = 1, ahead = 1, available = (0..10).toSet()))
        assertEquals(listOf(5, 4), PoolWindowCalculator.window(5, behind = 1, ahead = 1, available = setOf(4, 5)))
        assertEquals(listOf(5, 6, 4, 7), PoolWindowCalculator.window(5, behind = 1, ahead = 2, available = (0..10).toSet()))
        assertEquals(emptyList<Int>(), PoolWindowCalculator.window(-1, 1, 1, setOf(0)))
    }

    @Test
    fun `consecutive indices never share a slot`() {
        (0..50).forEach { current ->
            val window = PoolWindowCalculator.window(current, 1, 1, (0..60).toSet())
            assertEquals(window.size, window.map { PoolWindowCalculator.slotOf(it, 3) }.toSet().size)
        }
    }

    @Test
    fun `moving one page re-targets only the evicted slot`() {
        val ids: (Int) -> String = { "v$it" }
        // Holding 4, 5, 6 in slots 1, 2, 0; moving from 5 to 6 needs 7, which goes to slot 1 (where 4 was).
        val held = mapOf(1 to (4 to "v4"), 2 to (5 to "v5"), 0 to (6 to "v6"))
        val window = PoolWindowCalculator.window(6, 1, 1, (0..10).toSet())
        assertEquals(mapOf(1 to 7), PoolWindowCalculator.slotsToLoad(window, 3, held, ids))
    }

    @Test
    fun `a slot whose media changed is reloaded`() {
        val held = mapOf(0 to (0 to "old"))
        assertEquals(mapOf(0 to 0), PoolWindowCalculator.slotsToLoad(listOf(0), 3, held) { "new" })
    }
}
