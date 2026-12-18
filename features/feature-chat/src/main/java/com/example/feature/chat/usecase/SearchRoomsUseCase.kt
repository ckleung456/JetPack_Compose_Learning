package com.example.feature.chat.usecase

import com.example.domain.Result
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.module.domain.ChatRepository
import javax.inject.Inject

class SearchRoomsUseCase @Inject constructor(private val repository: ChatRepository) {
    suspend operator fun invoke(query: String): Result<List<RoomSummary>, ChatError> = repository.searchRooms(query)
}
