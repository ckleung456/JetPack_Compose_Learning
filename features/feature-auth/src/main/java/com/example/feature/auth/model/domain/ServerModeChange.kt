package com.example.feature.auth.model.domain

import com.example.auth.mode.AppMode
import com.example.domain.assistant.AssistantCommand

data class ServerModeChange(
    val command: AssistantCommand,
    val target: AppMode,
    val alreadyActive: Boolean,
)
