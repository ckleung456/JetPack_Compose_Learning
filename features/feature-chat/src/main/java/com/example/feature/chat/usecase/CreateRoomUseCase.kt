package com.example.feature.chat.usecase

import com.example.domain.Result
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.module.domain.ChatRepository
import javax.inject.Inject

/** Creates and joins a room; fails with [ChatError.NameTaken] when the name is already used. */
class CreateRoomUseCase @Inject constructor(private val repository: ChatRepository) {
    suspend operator fun invoke(name: String): Result<RoomSummary, ChatError> = repository.createRoom(name)
}
