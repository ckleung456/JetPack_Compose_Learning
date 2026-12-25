package com.example.feature.auth.module.navigation

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.example.feature.auth.api.AuthRoute
import com.example.feature.auth.ui.login.LoginRoot
import com.example.feature.auth.ui.register.RegisterRoot
import com.example.presentation.navigation.module.Navigator

@Composable
fun EntryProviderScope<NavKey>.AuthNavEntries(navigator: Navigator) {
    entry<AuthRoute.Login> {
        LoginRoot(onNavigateToRegister = { navigator.navigate(AuthRoute.Register) })
    }
    entry<AuthRoute.Register> {
        RegisterRoot(onNavigateBack = { navigator.goBack() })
    }
}

fun authScreensList() = listOf(
    AuthRoute.Login::class,
    AuthRoute.Register::class,
)
