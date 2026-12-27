package com.example.myapplication.module.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import com.example.presentation.navigation.model.BottomNavItem
import com.example.presentation.navigation.model.getSerializersConfig
import com.example.presentation.navigation.module.Navigator
import com.example.presentation.navigation.module.rememberNavigationState
import com.example.presentation.navigation.module.toEntries
import com.example.presentation.AppNavigationBar
import com.example.presentation.ImmersiveModeState
import com.example.presentation.LocalImmersiveMode
import com.example.presentation.LocalShellActions
import com.example.presentation.ShellActions
import com.example.feature.settings.api.SettingsRoute
import com.example.feature.settings.module.navigation.SettingsNavEntries
import com.example.feature.settings.module.navigation.settingsScreensList
import com.example.feature.assistant.ui.AssistantOverlay
import com.example.feature.chat.api.ChatRoute
import com.example.feature.chat.module.navigation.ChatNavEntries
import com.example.feature.chat.module.navigation.chatScreensList
import com.example.feature.chat.ui.fab.ChatFab
import com.example.feature.business.module.navigation.BusinessNavEntries
import com.example.feature.business.module.navigation.businessRouteTopDestination
import com.example.feature.business.module.navigation.businessScreensList
import com.example.feature.country.api.CountryRoute
import com.example.feature.country.module.navigation.CountryNavEntries
import com.example.feature.country.module.navigation.countryRouteTopDestination
import com.example.feature.country.module.navigation.countryScreensList
import com.example.feature.doordash.module.navigation.DoorDashNavEntries
import com.example.feature.doordash.module.navigation.doordashRouteTopDestination
import com.example.feature.doordash.module.navigation.doordashScreensList
import com.example.feature.video.module.navigation.VideoNavEntries
import com.example.feature.video.module.navigation.videoRouteTopDestination
import com.example.feature.video.module.navigation.videoScreensList
import com.example.myapplication.viewmodel.AppShellViewModel
import com.example.feature.assistant.navigation.toAppDestination
import com.example.feature.assistant.navigation.toNavKey
import com.example.myapplication.model.domain.ShellNavigationStep
import com.example.shared.lib.ObserveAsEvents
import com.example.shared.lib.assistant.NavigationRequest

/** Material's standard FloatingActionButton size; the chat button sits one button-plus-gap above the assistant's. */
private val FAB_SIZE = 56.dp

@Composable
fun AppFeatureNavigation(
    modifier: Modifier = Modifier,
    shellViewModel: AppShellViewModel = hiltViewModel(),
) {
    val topDestinations = listOf<Pair<NavKey, BottomNavItem>>(
        countryRouteTopDestination(),
        doordashRouteTopDestination(),
        businessRouteTopDestination(),
        videoRouteTopDestination()
    ).toMap()
    val navigationState = rememberNavigationState(
        startRoute = CountryRoute.Countries,
        topLevelRoutes = topDestinations.keys,
        serializableConfig = getSerializersConfig(
            screens = countryScreensList() +
                    doordashScreensList() +
                    businessScreensList() +
                    videoScreensList() +
                    chatScreensList() +
                    settingsScreensList()
        )
    )
    val navigator = remember {
        Navigator(navigationState)
    }
    // The screen on top of the current tab.
    val currentRoute = navigationState.backStacks[navigationState.topLevelRoute]?.lastOrNull()
    val currentRouteState = rememberUpdatedState(currentRoute)
    // The gear in every AppTopBar opens Settings over the current tab.
    val shellActions = remember(navigator) {
        ShellActions(openSettings = {
            if (currentRouteState.value != SettingsRoute.Settings) navigator.navigate(SettingsRoute.Settings)
        })
    }
    var isAssistantOpen by rememberSaveable { mutableStateOf(false) }
    // A screen (e.g. fullscreen video in landscape) can ask the shell to hide its chrome.
    val immersiveMode = remember { ImmersiveModeState() }

    // The assistant asks the shell to change screens; the shell tells it which tab is showing.
    ObserveAsEvents(shellViewModel.navigationRequests) { request ->
        when (request) {
            is NavigationRequest.To -> {
                val key = request.destination.toNavKey()
                // Settings is a screen on top of the current tab, not a tab: don't stack a second copy.
                if (key in topDestinations.keys || currentRouteState.value != key) {
                    navigator.navigate(key, resetAtFront = request.popToRoot)
                }
            }

            NavigationRequest.Back -> navigator.goBack()
        }
    }
    // Deep links (a tapped chat notification): the view model works out the steps from the screen showing now.
    ObserveAsEvents(shellViewModel.deepLinkSteps) { steps ->
        steps.forEach { step ->
            when (step) {
                is ShellNavigationStep.Navigate -> navigator.navigate(step.route)
                ShellNavigationStep.Back -> navigator.goBack()
            }
        }
    }
    LaunchedEffect(navigationState.topLevelRoute) {
        shellViewModel.onTabChanged(navigationState.topLevelRoute.toAppDestination())
    }
    LaunchedEffect(currentRoute) {
        shellViewModel.onRouteChanged(currentRoute)
    }

    CompositionLocalProvider(LocalImmersiveMode provides immersiveMode, LocalShellActions provides shellActions) {
        Scaffold(
            modifier = modifier,
            contentWindowInsets = WindowInsets(
                0,
                0,
                0,
                0
            ), // Only the bottom bar is the shell's; each screen's own Scaffold/AppTopBar handles the status bar.
            bottomBar = {
                if (!immersiveMode.isImmersive) AppNavigationBar(
                    selectedKey = navigationState.topLevelRoute,
                    items = topDestinations,
                    onSelectKey = {
                        navigator.navigate(it)
                    }
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)   // Tell nested insets users (screen Scaffolds, the assistant's imePadding) this space is taken, so they don't add it again.
            ) {
                NavDisplay(
                    modifier = Modifier.fillMaxSize(),
                    onBack = {
                        navigator.goBack()
                    },
                    entries = navigationState.toEntries(
                        entryProvider {
                            CountryNavEntries(navigator = navigator)
                            DoorDashNavEntries(navigator = navigator)
                            BusinessNavEntries(navigator = navigator)
                            VideoNavEntries()
                            ChatNavEntries(navigator = navigator)
                            SettingsNavEntries(navigator = navigator)
                        }
                    )
                )
                // App-wide chat button, stacked above the assistant's. Hidden on the chat screens themselves and
                // while the assistant's chat box is open over it.
                if (!immersiveMode.isImmersive && currentRoute !is ChatRoute && !isAssistantOpen) {
                    ChatFab(
                        onClick = { navigator.navigate(ChatRoute.Rooms) },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 16.dp, bottom = 16.dp + FAB_SIZE + 16.dp),
                    )
                }
                // App-wide assistant: floats above every screen, just over the bottom navigation bar. Not on the chat
                // screens, where it would cover their own buttons and message field.
                if (!immersiveMode.isImmersive && currentRoute !is ChatRoute) {
                    AssistantOverlay(
                        modifier = Modifier.padding(16.dp),
                        onOpenChange = { isAssistantOpen = it },
                    )
                }
            }
        }
    }
}
