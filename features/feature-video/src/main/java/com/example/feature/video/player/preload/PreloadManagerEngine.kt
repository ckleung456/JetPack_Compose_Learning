package com.example.feature.video.player.preload

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager
import com.example.feature.video.model.domain.ItemPlaybackState
import com.example.feature.video.model.domain.PlaybackEngineType
import com.example.feature.video.model.domain.Video
import com.example.feature.video.player.PreloadConfig
import com.example.feature.video.player.common.BasePlaybackEngine
import com.example.feature.video.player.common.MediaSourceFactoryProvider

/**
 * One ExoPlayer plus Media3's [DefaultPreloadManager]. The manager prepares and buffers the items around the current
 * one ([DistanceTargetStatusControl]); on a swipe the player takes the already-preloaded media source of the new item.
 *
 * Uses a single decoder, so it's light on memory and safe on devices that allow few concurrent codecs. Only the
 * current page renders video; the others show their thumbnail.
 */
@OptIn(UnstableApi::class)
class PreloadManagerEngine(
    context: Context,
    private val media: MediaSourceFactoryProvider,
    private val config: PreloadConfig,
) : BasePlaybackEngine(PlaybackEngineType.PRELOAD_MANAGER) {

    private var current = NO_INDEX
    private var playingIndex = NO_INDEX
    private var playingMediaId: String? = null

    private val mediaSourceFactory: MediaSource.Factory = media.mediaSourceFactory()
    private val builder = DefaultPreloadManager.Builder(context, DistanceTargetStatusControl(config) { current })
        .setMediaSourceFactory(mediaSourceFactory)
        .setLoadControl(media.newLoadControl())
    private val preloadManager: DefaultPreloadManager = builder.build()
    private val player: ExoPlayer = builder.buildExoPlayer().apply {
        repeatMode = Player.REPEAT_MODE_ONE
        addListener(stateListener(this) { playingIndex })
    }

    /** Items registered with the preload manager, by feed index. */
    private val registered = HashMap<Int, MediaItem>()

    override fun updateWindow(current: Int, items: Map<Int, Video>) {
        checkUsable()
        this.current = current

        // Let go of items far outside the window, or whose media changed.
        val keep = (current - config.behind - config.retainMargin)..(current + config.ahead + config.retainMargin)
        registered.entries.removeAll { (index, item) ->
            val stale = index !in keep || items[index]?.let { it.id != item.mediaId } == true
            if (stale) preloadManager.remove(item)
            stale
        }
        for (index in (current - config.behind)..(current + config.ahead)) {
            val video = items[index] ?: continue
            if (index !in registered) {
                val item = media.mediaItem(video)
                registered[index] = item
                preloadManager.add(item, index)
            }
        }

        val item = registered[current]
        if (item != null && (playingIndex != current || playingMediaId != item.mediaId)) {
            player.playWhenReady = false
            player.setMediaSource(preloadManager.getMediaSource(item) ?: mediaSourceFactory.createMediaSource(item))
            player.prepare()
            playingIndex = current
            playingMediaId = item.mediaId
            retainStates(emptyList())
            setState(current, ItemPlaybackState.Buffering)
        }
        preloadManager.setCurrentPlayingIndex(current)
        preloadManager.invalidate()

        publishPlayers(if (item != null) mapOf(current to player) else emptyMap())
    }

    override fun play() {
        if (isReleased || playingIndex != current) return
        player.play()
    }

    override fun pause() {
        if (isReleased) return
        player.pause()
    }

    override fun retry(index: Int) {
        if (isReleased || index != playingIndex) return
        if (player.playerError != null || player.playbackState == Player.STATE_IDLE) {
            setState(index, ItemPlaybackState.Buffering)
            player.prepare()
        }
    }

    override fun currentPosition(): Long = if (isReleased || playingIndex != current) 0 else player.currentPosition

    override fun seekTo(positionMs: Long) {
        if (isReleased || playingIndex != current) return
        player.seekTo(positionMs.coerceAtLeast(0))
    }

    override fun releasePlayers() {
        player.release()
        preloadManager.release()
        registered.clear()
    }
}
