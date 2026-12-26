package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.domain.ChatRoom
import com.example.feature.chat.model.domain.ChatRoomUi
import com.example.feature.chat.model.domain.toUi
import com.example.feature.chat.module.domain.ChatClock
import com.example.feature.chat.module.domain.ChatRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject

/** Joined rooms, most recently active first, as list rows. Emits again whenever any room changes. */
@ViewModelScoped
class ObserveRoomsUseCase @Inject constructor(
    private val repository: ChatRepository,
    private val clock: ChatClock,
) : FlowUseCase<Unit, List<ChatRoom>, ImmutableList<ChatRoomUi>>() {

    // A room with a join or leave on its way shows progress, whether the user or a retry on reconnect sent it.
    override suspend fun flowWork(input: Unit): Flow<List<ChatRoom>> =
        combine(repository.observeRooms(), repository.updatingRooms) { rooms, updating ->
            rooms.map { if (it.roomId in updating) it.copy(isUpdating = true) else it }
        }

    override suspend fun onSucceedDataHandling(intermediate: List<ChatRoom>): UseCaseOutputWithStatus.Success<ImmutableList<ChatRoomUi>> {
        val now = clock.now()
        return UseCaseOutputWithStatus.Success(intermediate.map { it.toUi(now) }.toImmutableList())
    }
}
