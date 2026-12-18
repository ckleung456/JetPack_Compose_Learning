package com.example.feature.chat.usecase

import com.example.domain.EmptyResult
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.module.domain.ChatRepository
import javax.inject.Inject

/** Sends a message; on failure it stays in the room marked failed, ready to resend. */
class SendMessageUseCase @Inject constructor(private val repository: ChatRepository) {
    suspend operator fun invoke(roomId: String, text: String): EmptyResult<ChatError> =
        repository.sendMessage(roomId, text)
}
