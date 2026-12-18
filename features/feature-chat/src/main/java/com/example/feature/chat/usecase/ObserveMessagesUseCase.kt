package com.example.feature.chat.usecase

import com.example.feature.chat.model.domain.ChatMessage
import com.example.feature.chat.module.domain.ChatRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/** A room's messages, newest first. */
class ObserveMessagesUseCase @Inject constructor(private val repository: ChatRepository) {
    operator fun invoke(roomId: String): Flow<List<ChatMessage>> = repository.observeMessages(roomId)
}
