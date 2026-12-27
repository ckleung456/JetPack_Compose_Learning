package com.example.myapplication.model.domain

import androidx.navigation3.runtime.NavKey

sealed interface ShellNavigationStep {
    data class Navigate(val route: NavKey) : ShellNavigationStep
    data object Back : ShellNavigationStep
}
