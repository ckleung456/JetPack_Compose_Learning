package com.example.feature.video.player.pool

/**
 * The pure arithmetic behind the player pool. Each feed index always maps to the same slot
 * (`index mod poolSize`). A window of consecutive indices no larger than the pool therefore never puts two
 * items in one slot, and moving the window by one page re-targets exactly one slot.
 */
object PoolWindowCalculator {

    /**
     * The indices the pool should hold, in loading priority: current first, then alternating ahead and behind
     * (next before previous). Only indices in [available] (loaded items) are included.
     */
    fun window(current: Int, behind: Int, ahead: Int, available: Set<Int>): List<Int> {
        if (current < 0) return emptyList()
        val ordered = mutableListOf(current)
        for (distance in 1..maxOf(behind, ahead)) {
            if (distance <= ahead) ordered += current + distance
            if (distance <= behind) ordered += current - distance
        }
        return ordered.filter { it >= 0 && it in available }
    }

    fun slotOf(index: Int, poolSize: Int): Int = Math.floorMod(index, poolSize)

    /**
     * Which slots must load something new: slot to the index it should hold. A slot is left alone when it already
     * holds that index with the same media.
     *
     * @param held what each slot holds now: slot to (index, mediaId).
     * @param mediaIdOf the media id of a window index.
     */
    fun slotsToLoad(
        window: List<Int>,
        poolSize: Int,
        held: Map<Int, Pair<Int, String>>,
        mediaIdOf: (Int) -> String,
    ): Map<Int, Int> = window
        .associateBy { slotOf(it, poolSize) }
        .filter { (slot, index) -> held[slot] != (index to mediaIdOf(index)) }
}
