package com.example.myapplication.model.domain

import androidx.compose.runtime.Immutable

@Immutable
sealed interface AppGateState {
    data object Splash : AppGateState
    data class AskServerMode(
        val serverUrl: String,
        val isChecking: Boolean,
        val isUnreachable: Boolean,
        val isInsecure: Boolean = false, // With isUnreachable: it answered but couldn't be verified.
    ) : AppGateState

    data object SignIn : AppGateState
    data object App : AppGateState
}