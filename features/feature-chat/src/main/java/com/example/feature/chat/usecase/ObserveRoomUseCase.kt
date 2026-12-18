package com.example.feature.chat.usecase

import com.example.feature.chat.model.domain.ChatRoom
import com.example.feature.chat.module.domain.ChatRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/** One joined room, or null once it is deleted. */
class ObserveRoomUseCase @Inject constructor(private val repository: ChatRepository) {
    operator fun invoke(roomId: String): Flow<ChatRoom?> = repository.observeRoom(roomId)
}
