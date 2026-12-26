package com.example.feature.chat.usecase

import com.example.domain.ErrorExcept
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.ChatRoom
import com.example.feature.chat.module.domain.ChatRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/**
 * The name of one joined room ([invoke]'s input is its id), updated when it changes. Fails with
 * [ChatError.RoomNotFound] once the room isn't on this device: deleted, or never joined (a stale notification).
 */
@ViewModelScoped
class ObserveRoomUseCase @Inject constructor(
    private val repository: ChatRepository,
) : FlowUseCase<String, ChatRoom, String>() {

    override suspend fun flowWork(input: String): Flow<ChatRoom> =
        repository.observeRoom(input).map { it ?: throw ErrorExcept(ChatError.RoomNotFound) }

    override suspend fun onSucceedDataHandling(intermediate: ChatRoom) =
        UseCaseOutputWithStatus.Success(intermediate.roomName)
}
