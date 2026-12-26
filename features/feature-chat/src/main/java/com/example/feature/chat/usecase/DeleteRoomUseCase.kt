package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.local.getOrThrow
import com.example.feature.chat.module.domain.ChatRepository
import com.example.feature.chat.module.push.ChatNotifier
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * Leaves a room and deletes it from the device; succeeds once the server confirms. Fails with the reason when it
 * can't, leaving the room as pending ([com.example.feature.chat.model.domain.RoomPending.LEAVE]) for [RetryRoomUseCase].
 */
@ViewModelScoped
class DeleteRoomUseCase @Inject constructor(
    private val repository: ChatRepository,
    private val notifier: ChatNotifier,
) : FlowUseCase<String, Unit, Unit>() {

    override suspend fun flowWork(input: String): Flow<Unit> = flow {
        // The user asked to leave: its notifications go now, even if the leave stays pending (which doesn't notify).
        notifier.cancel(input)
        repository.deleteRoom(input).getOrThrow()
        emit(Unit)
    }

    override suspend fun onSucceedDataHandling(intermediate: Unit) =
        UseCaseOutputWithStatus.Success(intermediate)
}
