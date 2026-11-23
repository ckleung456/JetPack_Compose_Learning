package com.example.feature.video.api

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable
sealed interface VideoRoute : NavKey {
    /** The vertical, swipeable short-video feed. */
    @Serializable
    data object Feed : VideoRoute
}
