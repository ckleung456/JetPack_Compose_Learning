package com.example.feature.video.module.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SmartDisplay
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.example.feature.video.R
import com.example.feature.video.api.VideoRoute
import com.example.feature.video.ui.screens.VideoFeedRoot
import com.example.presentation.navigation.model.BottomNavItem

@Composable
fun EntryProviderScope<NavKey>.VideoNavEntries() {
    entry<VideoRoute.Feed> {
        VideoFeedRoot()
    }
}

fun videoScreensList() = listOf(
    VideoRoute.Feed::class,
)

@Composable
fun videoRouteTopDestination(): Pair<NavKey, BottomNavItem> = Pair(
    VideoRoute.Feed, BottomNavItem(
        icon = Icons.Outlined.SmartDisplay,
        title = stringResource(R.string.title_videos)
    )
)
