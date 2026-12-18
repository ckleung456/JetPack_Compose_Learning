package com.example.feature.chat.usecase

import com.example.feature.chat.module.domain.ChatRepository
import com.example.feature.chat.module.push.ChatNotifier
import javax.inject.Inject

/** Leaves the room and deletes it from this device only. */
class DeleteRoomUseCase @Inject constructor(
    private val repository: ChatRepository,
    private val notifier: ChatNotifier,
) {
    suspend operator fun invoke(roomId: String) {
        repository.deleteRoom(roomId)
        notifier.cancel(roomId)
    }
}
