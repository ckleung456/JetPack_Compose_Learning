package com.example.feature.chat.usecase

import com.example.domain.EmptyResult
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.module.domain.ChatRepository
import javax.inject.Inject

class ResendMessageUseCase @Inject constructor(private val repository: ChatRepository) {
    suspend operator fun invoke(messageId: String): EmptyResult<ChatError> = repository.resendMessage(messageId)
}
