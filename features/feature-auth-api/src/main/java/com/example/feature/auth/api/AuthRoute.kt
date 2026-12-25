package com.example.feature.auth.api

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** The signed-out screens. The app shows them instead of its tabs until someone signs in. */
@Serializable
sealed interface AuthRoute : NavKey {

    @Serializable
    data object Login : AuthRoute

    @Serializable
    data object Register : AuthRoute
}
