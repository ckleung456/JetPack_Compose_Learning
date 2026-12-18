package com.example.feature.chat.api

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable
sealed interface ChatRoute : NavKey {

    @Serializable
    data object Rooms : ChatRoute

    @Serializable
    data class Room(val roomId: String) : ChatRoute
}
