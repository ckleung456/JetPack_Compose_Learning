package com.example.feature.settings.api

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** The Settings screen, opened from the gear in any top bar (or by the assistant). Not a tab. */
@Serializable
sealed interface SettingsRoute : NavKey {

    @Serializable
    data object Settings : SettingsRoute
}
