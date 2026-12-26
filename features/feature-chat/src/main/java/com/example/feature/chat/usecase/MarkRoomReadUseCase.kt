package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.module.domain.ChatRepository
import com.example.feature.chat.module.push.ChatNotifier
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/** Marks everything in a room ([invoke]'s input is its id) as read and clears its notification. Emits once. */
@ViewModelScoped
class MarkRoomReadUseCase @Inject constructor(
    private val repository: ChatRepository,
    private val notifier: ChatNotifier,
) : FlowUseCase<String, Unit, Unit>() {

    override suspend fun flowWork(input: String): Flow<Unit> = flow {
        repository.markRead(input)
        notifier.cancel(input)
        emit(Unit)
    }

    override suspend fun onSucceedDataHandling(intermediate: Unit) =
        UseCaseOutputWithStatus.Success(intermediate)
}
