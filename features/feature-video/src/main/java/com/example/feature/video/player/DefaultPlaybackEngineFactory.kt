package com.example.feature.video.player

import android.content.Context
import com.example.feature.video.model.domain.PlaybackEngineType
import com.example.feature.video.player.common.MediaSourceFactoryProvider
import com.example.feature.video.player.pool.PlayerPoolEngine
import com.example.feature.video.player.preload.PreloadManagerEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

class DefaultPlaybackEngineFactory @Inject constructor(
    @ApplicationContext private val context: Context,
    private val media: MediaSourceFactoryProvider,
    private val config: PreloadConfig,
) : PlaybackEngineFactory {
    override fun create(type: PlaybackEngineType): VideoPlaybackEngine = when (type) {
        PlaybackEngineType.PRELOAD_MANAGER -> PreloadManagerEngine(context, media, config)
        PlaybackEngineType.PLAYER_POOL -> PlayerPoolEngine(context, media, config)
    }
}
