package com.example.feature.auth.usecase

import com.example.auth.mode.AppMode
import com.example.auth.mode.ServerModeRepository
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantOutcome
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.domain.assistant.outcome
import com.example.domain.assistant.success
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.R
import com.example.feature.auth.api.AuthRequest
import com.example.feature.auth.api.ServerModeChoice
import com.example.feature.auth.model.domain.ServerModeError
import com.example.shared.lib.awaitOutcome
import javax.inject.Inject

/**
 * Runs the assistant's "switch to server / local mode" and words the answer. The command itself is the user's
 * confirmation, so switching to no server signs out without asking again (the answer says so).
 */
class HandleServerModeCommandUseCase @Inject constructor(
    private val modes: ServerModeRepository,
    private val setServerMode: SetServerModeUseCase,
) {
    suspend operator fun invoke(command: AssistantCommand): AssistantOutcome {
        val request = AuthRequest.from(command) as? AuthRequest.SetServerMode
            ?: return command.outcome(AssistantOutcomeStatus.INVALID_ARGUMENT)
        val target = when (request.mode) {
            ServerModeChoice.SERVER -> AppMode.SERVER
            ServerModeChoice.LOCAL -> AppMode.LOCAL
        }
        if (modes.current() == target) {
            return command.success(
                resId = if (target == AppMode.SERVER) {
                    R.string.assistant_server_mode_already_server
                } else {
                    R.string.assistant_server_mode_already_local
                }
            )
        }
        return when (val output = setServerMode(target).awaitOutcome()) {
            is UseCaseOutputWithStatus.Success -> command.success(
                resId = if (target == AppMode.SERVER) {
                    R.string.assistant_server_mode_server
                } else {
                    R.string.assistant_server_mode_local
                }
            )

            is UseCaseOutputWithStatus.Failed -> when (val error = output.error) {
                is ServerModeError.Unreachable ->
                    command.outcome(
                        status = AssistantOutcomeStatus.FAILED,
                        resId = if (error.insecure) {
                            R.string.assistant_server_mode_insecure
                        } else {
                            R.string.assistant_server_mode_unreachable
                        },
                        error.serverUrl
                    )

                else -> command.outcome(
                    status = AssistantOutcomeStatus.FAILED,
                    resId = R.string.assistant_server_mode_failed
                )
            }

            is UseCaseOutputWithStatus.Progress -> command.outcome(
                status = AssistantOutcomeStatus.FAILED,
                resId = R.string.assistant_server_mode_failed
            )
        }
    }
}
