package com.example.feature.chat.usecase

import com.example.feature.chat.model.domain.ConnectionState
import com.example.feature.chat.module.domain.ChatRepository
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

class ObserveConnectionUseCase @Inject constructor(private val repository: ChatRepository) {
    operator fun invoke(): StateFlow<ConnectionState> = repository.connectionState
}
