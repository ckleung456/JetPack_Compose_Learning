package com.example.myapplication.model.domain

import com.example.feature.chat.api.ChatRoute

/** The room a deep link opens ([target]) and the back-stack [steps] that get there; none when it is already showing. */
data class OpenRoomResult(
    val target: ChatRoute,
    val steps: List<ShellNavigationStep>
)
