package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.local.getOrThrow
import com.example.feature.chat.module.domain.ChatRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * Loads a page of the messages a long absence left out of a room ([invoke]'s input is its id). Emits whether more
 * are left to load.
 */
@ViewModelScoped
class LoadOlderMessagesUseCase @Inject constructor(
    private val repository: ChatRepository,
) : FlowUseCase<String, Boolean, Boolean>() {

    override suspend fun flowWork(input: String): Flow<Boolean> = flow {
        emit(repository.loadOlder(input).getOrThrow())
    }

    override suspend fun onSucceedDataHandling(intermediate: Boolean) =
        UseCaseOutputWithStatus.Success(intermediate)
}
