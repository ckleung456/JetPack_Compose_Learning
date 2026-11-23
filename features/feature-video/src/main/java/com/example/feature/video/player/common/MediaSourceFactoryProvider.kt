package com.example.feature.video.player.common

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import com.example.feature.video.model.domain.Video
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class VideoCache

/**
 * What both playback engines share: media items, media sources that read through the app-wide disk cache (so a
 * video that left the preload window still replays from disk), retrying loads, and a load control sized for short
 * clips.
 */
@OptIn(UnstableApi::class)
@Singleton
class MediaSourceFactoryProvider @Inject constructor(
    @ApplicationContext context: Context,
    @VideoCache cache: Cache,
) {
    private val dataSourceFactory: DataSource.Factory = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(
            DefaultDataSource.Factory(
                context,
                DefaultHttpDataSource.Factory()
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(TIMEOUT_MILLIS)
                    .setReadTimeoutMs(TIMEOUT_MILLIS),
            )
        )
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    /** A new factory; each engine gets its own (factories hold per-player state). */
    fun mediaSourceFactory(): MediaSource.Factory = DefaultMediaSourceFactory(dataSourceFactory)
        .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(LOAD_RETRIES))

    fun mediaItem(video: Video): MediaItem = MediaItem.Builder()
        .setMediaId(video.id)
        .setUri(video.videoUrl)
        .apply { if (video.isHls) setMimeType(MimeTypes.APPLICATION_M3U8) }
        .build()

    /**
     * Small buffers: clips are short and several players may buffer at once, so memory matters more than riding out
     * long network stalls. Playback starts after half a second of media.
     */
    fun newLoadControl(): LoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            /* minBufferMs = */ 5_000,
            /* maxBufferMs = */ 15_000,
            /* bufferForPlaybackMs = */ 500,
            /* bufferForPlaybackAfterRebufferMs = */ 1_500,
        )
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()

    companion object {
        /** Disk cache size shared by all videos (least recently used are evicted). */
        const val CACHE_BYTES: Long = 200L * 1024 * 1024
        private const val TIMEOUT_MILLIS = 10_000
        /** Retries per failed load before the player reports an error. */
        private const val LOAD_RETRIES = 6
    }
}
