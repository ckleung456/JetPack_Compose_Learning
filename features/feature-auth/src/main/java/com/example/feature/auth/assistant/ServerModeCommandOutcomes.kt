package com.example.feature.auth.assistant

import com.example.domain.Error
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantOutcome
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.domain.assistant.outcome
import com.example.feature.auth.R
import com.example.feature.auth.model.domain.ServerModeError

fun AssistantCommand.serverModeFailure(error: Error): AssistantOutcome = when (error) {
    ServerModeError.NotAServerModeCommand -> outcome(AssistantOutcomeStatus.INVALID_ARGUMENT)
    ServerModeError.ServerOnly -> outcome(
        status = AssistantOutcomeStatus.FAILED,
        resId = R.string.assistant_server_mode_failed
    )

    is ServerModeError.Unreachable -> outcome(
        status = AssistantOutcomeStatus.FAILED,
        resId = if (error.insecure) {
            R.string.assistant_server_mode_insecure
        } else {
            R.string.assistant_server_mode_unreachable
        },
        error.serverUrl
    )

    else -> outcome(
        status = AssistantOutcomeStatus.FAILED,
        resId = R.string.assistant_server_mode_failed
    )
}
