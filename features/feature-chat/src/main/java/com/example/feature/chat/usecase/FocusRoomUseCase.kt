package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.module.domain.ChatRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/** Tells the server which room is on screen, so it sends that room's messages in full. Emits once. */
@ViewModelScoped
class FocusRoomUseCase @Inject constructor(
    private val repository: ChatRepository,
) : FlowUseCase<FocusRoomUseCase.Input, Unit, Unit>() {

    data class Input(val roomId: String, val visible: Boolean)

    override suspend fun flowWork(input: Input): Flow<Unit> = flow {
        emit(repository.focusRoom(input.roomId, input.visible))
    }

    override suspend fun onSucceedDataHandling(intermediate: Unit) =
        UseCaseOutputWithStatus.Success(intermediate)
}
