package com.example.presentation

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

@Immutable
data class ShellActions(val openSettings: (() -> Unit)? = null)

val LocalShellActions = staticCompositionLocalOf { ShellActions() }

object ShellTestTags {
    const val SETTINGS_BUTTON = "shell_settings_button"
}
