package com.example.feature.chat.usecase

import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.module.domain.ChatRepository
import javax.inject.Inject

class JoinRoomUseCase @Inject constructor(private val repository: ChatRepository) {
    suspend operator fun invoke(room: RoomSummary) = repository.joinRoom(room)
}
