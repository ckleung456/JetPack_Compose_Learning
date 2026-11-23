package com.example.feature.video.model.domain

import androidx.compose.runtime.Immutable

/** Playback state of one feed item (by index), as reported by the active playback engine. */
@Immutable
sealed interface ItemPlaybackState {
    data object Idle : ItemPlaybackState
    data object Buffering : ItemPlaybackState
    data object Ready : ItemPlaybackState
    data class Error(val message: String?) : ItemPlaybackState
}
