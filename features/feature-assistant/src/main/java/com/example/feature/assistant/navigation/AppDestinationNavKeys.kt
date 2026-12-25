package com.example.feature.assistant.navigation

import androidx.navigation3.runtime.NavKey
import com.example.domain.assistant.AppDestination
import com.example.feature.business.api.BusinessRoute
import com.example.feature.country.api.CountryRoute
import com.example.feature.doordash.api.DoordashRoute
import com.example.feature.settings.api.SettingsRoute
import com.example.feature.video.api.VideoRoute

/** The tab (top-level route) for each assistant destination, from the feature API modules. */
fun AppDestination.toNavKey(): NavKey = when (this) {
    AppDestination.COUNTRIES -> CountryRoute.Countries
    AppDestination.DOORDASH -> DoordashRoute.Restaurants
    AppDestination.BUSINESS -> BusinessRoute.Businesses
    AppDestination.VIDEO -> VideoRoute.Feed
    AppDestination.SETTINGS -> SettingsRoute.Settings
}

/** The assistant destination for a tab, or `null` for a route that is not a tab. */
fun NavKey.toAppDestination(): AppDestination? = AppDestination.entries.firstOrNull { it.toNavKey() == this }
