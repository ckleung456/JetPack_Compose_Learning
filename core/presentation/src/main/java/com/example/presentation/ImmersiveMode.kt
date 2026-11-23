package com.example.presentation

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Lets a screen take the whole window (e.g. a fullscreen video in landscape). While [isImmersive] is true the app
 * shell hides its own chrome (bottom bar, assistant). Screens set it and must clear it when they leave.
 */
@Stable
class ImmersiveModeState {
    var isImmersive: Boolean by mutableStateOf(false)
}

/** Provided by the app shell; the default instance is only for previews and tests. */
val LocalImmersiveMode = staticCompositionLocalOf { ImmersiveModeState() }
