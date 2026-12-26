package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.local.getOrThrow
import com.example.feature.chat.module.domain.ChatRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/** Sends a failed message ([invoke]'s input is its id) again; emits once when the server confirms it. */
@ViewModelScoped
class ResendMessageUseCase @Inject constructor(
    private val repository: ChatRepository,
) : FlowUseCase<String, Unit, Unit>() {

    override suspend fun flowWork(input: String): Flow<Unit> = flow {
        emit(repository.resendMessage(input).getOrThrow())
    }

    override suspend fun onSucceedDataHandling(intermediate: Unit) =
        UseCaseOutputWithStatus.Success(intermediate)
}
