package com.example.feature.video.model.domain

/** How upcoming videos are preloaded. Both engines read and write the same disk cache. */
enum class PlaybackEngineType {
    /**
     * One ExoPlayer plus Media3's `DefaultPreloadManager`, which prepares the next videos as media sources.
     * Uses one hardware decoder and little memory; the next page shows its thumbnail while you drag.
     */
    PRELOAD_MANAGER,

    /**
     * A pool of ExoPlayers (previous, current, next), each prepared ahead of time. Neighbour pages show a live
     * first frame while you drag, at the cost of one decoder and buffer per player.
     */
    PLAYER_POOL,
}

data class VideoSettings(
    val autoplay: Boolean = true,
    val engine: PlaybackEngineType = PlaybackEngineType.PRELOAD_MANAGER,
)
