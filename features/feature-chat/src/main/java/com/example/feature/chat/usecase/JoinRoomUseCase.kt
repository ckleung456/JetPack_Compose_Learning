package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.module.domain.ChatRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

@ViewModelScoped
class JoinRoomUseCase @Inject constructor(
    private val repository: ChatRepository,
) : FlowUseCase<RoomSummary, RoomSummary, String>() {

    override suspend fun flowWork(input: RoomSummary): Flow<RoomSummary> = flow {
        repository.joinRoom(input)
        emit(input)
    }

    override suspend fun onSucceedDataHandling(intermediate: RoomSummary) = UseCaseOutputWithStatus.Success(intermediate.roomId)
}
