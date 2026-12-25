package com.example.presentation.settings

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

interface SettingsSection {
    /** Stable id, also used as a test tag. */
    val key: String

    /** Lower comes first. */
    val order: Int

    @get:StringRes
    val title: Int

    @Composable
    fun Content(modifier: Modifier)
}
