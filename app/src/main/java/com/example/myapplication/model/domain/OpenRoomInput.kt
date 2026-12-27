package com.example.myapplication.model.domain

import androidx.navigation3.runtime.NavKey

/** A tapped chat notification's [roomId], and the screen on top of the current tab ([currentRoute], null before the UI starts). */
data class OpenRoomInput(
    val roomId: String?,
    val currentRoute: NavKey?,
)
