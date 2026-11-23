package com.example.feature.video.player.common

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.example.feature.video.model.domain.ItemPlaybackState
import com.example.feature.video.model.domain.PlaybackEngineType
import com.example.feature.video.player.VideoPlaybackEngine
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** State plumbing shared by the engines: per-item playback state, player bindings and the released guard. */
abstract class BasePlaybackEngine(final override val type: PlaybackEngineType) : VideoPlaybackEngine {

    private val _playbackStates = MutableStateFlow<ImmutableMap<Int, ItemPlaybackState>>(persistentMapOf())
    final override val playbackStates: StateFlow<ImmutableMap<Int, ItemPlaybackState>> = _playbackStates.asStateFlow()

    private val _players = MutableStateFlow<ImmutableMap<Int, Player>>(persistentMapOf())
    final override val players: StateFlow<ImmutableMap<Int, Player>> = _players.asStateFlow()

    protected var isReleased: Boolean = false
        private set

    protected fun setState(index: Int, state: ItemPlaybackState) {
        if (index < 0) return
        _playbackStates.update { (it + (index to state)).toImmutableMap() }
    }

    /** Drops states of items the engine no longer holds. */
    protected fun retainStates(indices: Collection<Int>) {
        _playbackStates.update { states -> states.filterKeys { it in indices }.toImmutableMap() }
    }

    protected fun publishPlayers(bindings: Map<Int, Player>) {
        _players.value = bindings.toImmutableMap()
    }

    /** Reports a player's state against whichever feed index it holds at the time ([indexOf]). */
    protected fun stateListener(player: Player, indexOf: () -> Int): Player.Listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val state = when (playbackState) {
                Player.STATE_BUFFERING -> ItemPlaybackState.Buffering
                Player.STATE_READY, Player.STATE_ENDED -> ItemPlaybackState.Ready
                else -> player.playerError?.let { ItemPlaybackState.Error(it.describe()) } ?: ItemPlaybackState.Idle
            }
            setState(indexOf(), state)
        }

        override fun onPlayerError(error: PlaybackException) {
            setState(indexOf(), ItemPlaybackState.Error(error.describe()))
        }
    }

    final override fun release() {
        if (isReleased) return
        isReleased = true
        publishPlayers(emptyMap())
        retainStates(emptyList())
        releasePlayers()
    }

    protected abstract fun releasePlayers()

    protected fun checkUsable() = check(!isReleased) { "$type engine was released" }

    private fun PlaybackException.describe(): String = message?.takeIf { it.isNotBlank() } ?: errorCodeName

    protected companion object {
        const val NO_INDEX = -1
    }
}
