package com.example.feature.auth.usecase

import com.example.auth.mode.AppMode
import com.example.auth.mode.ServerModeRepository
import com.example.domain.ErrorExcept
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantOutcome
import com.example.domain.assistant.success
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.R
import com.example.feature.auth.api.AuthRequest
import com.example.feature.auth.api.ServerModeChoice
import com.example.feature.auth.model.domain.ServerModeChange
import com.example.feature.auth.model.domain.ServerModeError
import com.example.shared.lib.FlowUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import javax.inject.Inject

class HandleServerModeCommandUseCase @Inject constructor(
    private val modes: ServerModeRepository,
    private val setServerMode: SetServerModeUseCase,
) : FlowUseCase<AssistantCommand, ServerModeChange, AssistantOutcome>() {
    companion object {
        private const val FILTERED = "filtered above"
    }

    override suspend fun flowWork(input: AssistantCommand): Flow<ServerModeChange> {
        val request = AuthRequest.from(input) as? AuthRequest.SetServerMode
            ?: throw ErrorExcept(ServerModeError.NotAServerModeCommand)
        val target = when (request.mode) {
            ServerModeChoice.SERVER -> AppMode.SERVER
            ServerModeChoice.LOCAL -> AppMode.LOCAL
        }
        if (modes.current() == target) return flowOf(
            ServerModeChange(command = input, target = target, alreadyActive = true)
        )

        return setServerMode(target)
            .filterNot { it is UseCaseOutputWithStatus.Progress }
            .map { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Success -> ServerModeChange(
                        command = input, target = output.result, alreadyActive = false
                    )

                    is UseCaseOutputWithStatus.Failed -> throw ErrorExcept(output.error)
                    is UseCaseOutputWithStatus.Progress -> error(FILTERED)
                }
            }
    }

    override suspend fun onSucceedDataHandling(intermediate: ServerModeChange) =
        UseCaseOutputWithStatus.Success(intermediate.toOutcome())

    private fun ServerModeChange.toOutcome(): AssistantOutcome = command.success(
        resId = when {
            alreadyActive && target == AppMode.SERVER -> R.string.assistant_server_mode_already_server
            alreadyActive -> R.string.assistant_server_mode_already_local
            target == AppMode.SERVER -> R.string.assistant_server_mode_server
            else -> R.string.assistant_server_mode_local
        }
    )
}
