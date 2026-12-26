package com.example.feature.chat.usecase

import com.example.domain.ErrorExcept
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.RoomPending
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.model.local.getOrThrow
import com.example.feature.chat.module.domain.ChatRepository
import com.example.feature.chat.module.push.ChatNotifier
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * Sends a room's pending join or leave to the server again. Succeeds with what it finished (null when nothing was
 * pending any more); fails with the reason, and the room stays pending.
 */
@ViewModelScoped
class RetryRoomUseCase @Inject constructor(
    private val repository: ChatRepository,
    private val notifier: ChatNotifier,
) : FlowUseCase<String, RoomPending?, RoomPending?>() {

    override suspend fun flowWork(input: String): Flow<RoomPending?> = flow {
        val room =
            repository.observeRoom(input).first() ?: throw ErrorExcept(ChatError.RoomNotFound)
        when (room.pending) {
            RoomPending.JOIN -> repository.joinRoom(RoomSummary(room.roomId, room.roomName))
                .getOrThrow()

            RoomPending.LEAVE -> {
                notifier.cancel(room.roomId)
                repository.deleteRoom(room.roomId).getOrThrow()
            }

            null -> Unit
        }
        emit(room.pending)
    }

    override suspend fun onSucceedDataHandling(intermediate: RoomPending?) =
        UseCaseOutputWithStatus.Success(intermediate)
}
