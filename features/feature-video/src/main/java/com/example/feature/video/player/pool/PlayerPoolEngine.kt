package com.example.feature.video.player.pool

import android.content.Context
import android.os.HandlerThread
import android.os.Process
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import com.example.feature.video.model.domain.ItemPlaybackState
import com.example.feature.video.model.domain.PlaybackEngineType
import com.example.feature.video.model.domain.Video
import com.example.feature.video.player.PreloadConfig
import com.example.feature.video.player.common.BasePlaybackEngine
import com.example.feature.video.player.common.MediaSourceFactoryProvider

/**
 * Keeps [PreloadConfig.poolSize] ExoPlayers (by default previous, current and next), each prepared and paused on
 * its item, so a swipe starts the next video instantly and neighbour pages show a live first frame while dragging.
 *
 * Players are created on first use and reused by slot ([PoolWindowCalculator]). They share one playback thread, so
 * the pool doesn't cost a thread per player.
 */
@OptIn(UnstableApi::class)
class PlayerPoolEngine(
    private val context: Context,
    private val media: MediaSourceFactoryProvider,
    private val config: PreloadConfig,
) : BasePlaybackEngine(PlaybackEngineType.PLAYER_POOL) {

    private class Slot(val player: ExoPlayer) {
        var index: Int = NO_INDEX
        var mediaId: String? = null
    }

    /** Shared by all pool players; audio priority, as ExoPlayer expects of a playback thread. */
    private val playbackThread = HandlerThread("VideoPool:Playback", Process.THREAD_PRIORITY_AUDIO).apply { start() }
    private val mediaSourceFactory: MediaSource.Factory = media.mediaSourceFactory()
    private val slots = arrayOfNulls<Slot>(config.poolSize)
    private var current = NO_INDEX

    private val currentSlot: Slot? get() = slots.firstOrNull { it != null && it.index == current && current != NO_INDEX }

    override fun updateWindow(current: Int, items: Map<Int, Video>) {
        checkUsable()
        val previous = this.current
        this.current = current

        val window = PoolWindowCalculator.window(current, config.poolBehind, config.poolAhead, items.keys)
        val held = slots.withIndex()
            .mapNotNull { (slot, s) -> s?.mediaId?.let { id -> slot to (s.index to id) } }
            .toMap()
        val toLoad = PoolWindowCalculator.slotsToLoad(window, config.poolSize, held) { items.getValue(it).id }
        // Window order is load priority (current first), so prepare in that order.
        window.forEach { index ->
            val slotIndex = PoolWindowCalculator.slotOf(index, config.poolSize)
            if (toLoad[slotIndex] != index) return@forEach
            val video = items.getValue(index)
            val slot = slots[slotIndex] ?: createSlot().also { slots[slotIndex] = it }
            slot.index = index
            slot.mediaId = video.id
            slot.player.playWhenReady = false
            slot.player.setMediaSource(mediaSourceFactory.createMediaSource(media.mediaItem(video)))
            slot.player.prepare()
            setState(index, ItemPlaybackState.Buffering)
        }

        // Only the current item may play; the one we swiped away from restarts from the top next time.
        slots.forEach { slot ->
            if (slot == null || slot.index == current) return@forEach
            slot.player.playWhenReady = false
            if (slot.index == previous) slot.player.seekTo(0)
        }

        val bindings = slots.filterNotNull().filter { it.index in window }.associate { it.index to it.player as Player }
        publishPlayers(bindings)
        retainStates(bindings.keys)
    }

    override fun play() {
        if (isReleased) return
        currentSlot?.player?.play()
    }

    override fun pause() {
        if (isReleased) return
        currentSlot?.player?.pause()
    }

    override fun retry(index: Int) {
        if (isReleased) return
        val slot = slots.firstOrNull { it?.index == index } ?: return
        if (slot.player.playerError != null || slot.player.playbackState == Player.STATE_IDLE) {
            setState(index, ItemPlaybackState.Buffering)
            slot.player.prepare()
        }
    }

    override fun currentPosition(): Long = if (isReleased) 0 else currentSlot?.player?.currentPosition ?: 0

    override fun seekTo(positionMs: Long) {
        if (isReleased) return
        currentSlot?.player?.seekTo(positionMs.coerceAtLeast(0))
    }

    override fun releasePlayers() {
        slots.forEachIndexed { i, slot ->
            slot?.player?.release()
            slots[i] = null
        }
        playbackThread.quitSafely()
    }

    private fun createSlot(): Slot {
        val player = ExoPlayer.Builder(context)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(media.newLoadControl())
            .setPlaybackLooper(playbackThread.looper)
            .build()
            .apply { repeatMode = Player.REPEAT_MODE_ONE }
        val slot = Slot(player)
        player.addListener(stateListener(player) { slot.index })
        return slot
    }
}
