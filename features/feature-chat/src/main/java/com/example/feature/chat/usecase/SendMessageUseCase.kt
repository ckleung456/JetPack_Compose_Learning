package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.local.getOrThrow
import com.example.feature.chat.module.domain.ChatRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * Sends a message; emits once when the server confirms it. If it can't be sent it fails with a [ChatError], but the
 * message stays in the room marked failed with a resend button, so callers usually have nothing more to show.
 */
@ViewModelScoped
class SendMessageUseCase @Inject constructor(
    private val repository: ChatRepository,
) : FlowUseCase<SendMessageUseCase.Input, Unit, Unit>() {

    data class Input(val roomId: String, val text: String)

    override fun isValidInput(input: Input): Boolean = input.text.isNotBlank()

    override suspend fun flowWork(input: Input): Flow<Unit> = flow {
        emit(repository.sendMessage(input.roomId, input.text).getOrThrow())
    }

    override suspend fun onSucceedDataHandling(intermediate: Unit) =
        UseCaseOutputWithStatus.Success(intermediate)
}
