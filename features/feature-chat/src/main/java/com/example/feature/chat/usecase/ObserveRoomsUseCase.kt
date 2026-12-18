package com.example.feature.chat.usecase

import com.example.feature.chat.model.domain.ChatRoom
import com.example.feature.chat.module.domain.ChatRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/** Joined rooms, most recently active first. */
class ObserveRoomsUseCase @Inject constructor(private val repository: ChatRepository) {
    operator fun invoke(): Flow<List<ChatRoom>> = repository.observeRooms()
}
