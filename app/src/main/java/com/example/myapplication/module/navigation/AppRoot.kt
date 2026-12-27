package com.example.myapplication.module.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import com.example.feature.auth.ui.gate.ServerModeDialog
import com.example.feature.auth.api.AuthRoute
import com.example.feature.auth.module.navigation.AuthNavEntries
import com.example.feature.auth.module.navigation.authScreensList
import com.example.myapplication.model.domain.AppGateAction
import com.example.myapplication.model.domain.AppGateState
import com.example.myapplication.viewmodel.AppShellViewModel
import com.example.myapplication.viewmodel.AuthGateViewModel
import com.example.presentation.navigation.model.getSerializersConfig
import com.example.presentation.navigation.module.Navigator
import com.example.presentation.navigation.module.rememberNavigationState
import com.example.presentation.navigation.module.toEntries

object AppRootTestTags {
    const val SPLASH = "app_splash"
}

/**
 * Renders the gate state: a splash while the stored session is read (once per process, e.g. after process death),
 * the "have you started the local server?" question on first launch, sign in / register in server mode while signed
 * out, and the app (signed in, or without the server). Signing out from anywhere (or the
 * session ending on the server) drops straight back to sign in. A chat deep link that arrives while signed out waits
 * in [AppShellViewModel] until the app is shown.
 */
@Composable
fun AppRoot(
    shellViewModel: AppShellViewModel,
    modifier: Modifier = Modifier,
    gateViewModel: AuthGateViewModel = hiltViewModel(),
) {
    val state by gateViewModel.state.collectAsStateWithLifecycle()
    when (val gate = state) {
        AppGateState.Splash -> Splash(modifier)
        is AppGateState.AskServerMode -> {
            Splash(modifier)
            ServerModeDialog(
                serverUrl = gate.serverUrl,
                isChecking = gate.isChecking,
                isUnreachable = gate.isUnreachable,
                isInsecure = gate.isInsecure,
                onYes = { gateViewModel.onAction(AppGateAction.OnUseServer) },
                onNo = { gateViewModel.onAction(AppGateAction.OnContinueWithoutServer) },
            )
        }
        AppGateState.SignIn -> AuthNavigation(modifier)
        AppGateState.App -> AppFeatureNavigation(modifier = modifier, shellViewModel = shellViewModel)
    }
}

@Composable
private fun AuthNavigation(modifier: Modifier = Modifier) {
    val navigationState = rememberNavigationState(
        startRoute = AuthRoute.Login,
        topLevelRoutes = setOf(AuthRoute.Login),
        serializableConfig = getSerializersConfig(screens = authScreensList()),
    )
    val navigator = remember { Navigator(navigationState) }
    NavDisplay(
        modifier = modifier,
        onBack = { navigator.goBack() },
        entries = navigationState.toEntries(
            entryProvider { AuthNavEntries(navigator = navigator) }
        ),
    )
}

@Composable
private fun Splash(modifier: Modifier = Modifier) {
    Surface(modifier = modifier.testTag(AppRootTestTags.SPLASH), color = MaterialTheme.colorScheme.background) {
        Box(contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    }
}
