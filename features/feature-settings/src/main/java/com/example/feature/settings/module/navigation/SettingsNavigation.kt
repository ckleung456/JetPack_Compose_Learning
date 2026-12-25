package com.example.feature.settings.module.navigation

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.example.feature.settings.api.SettingsRoute
import com.example.feature.settings.ui.SettingsRoot
import com.example.presentation.navigation.module.Navigator

@Composable
fun EntryProviderScope<NavKey>.SettingsNavEntries(navigator: Navigator) {
    entry<SettingsRoute.Settings> {
        SettingsRoot(onBack = navigator::goBack)
    }
}

fun settingsScreensList() = listOf(
    SettingsRoute.Settings::class,
)
