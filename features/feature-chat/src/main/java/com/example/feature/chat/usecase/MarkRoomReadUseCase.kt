package com.example.feature.chat.usecase

import com.example.feature.chat.module.domain.ChatRepository
import com.example.feature.chat.module.push.ChatNotifier
import javax.inject.Inject

/** Marks everything in the room as read and clears its notification. */
class MarkRoomReadUseCase @Inject constructor(
    private val repository: ChatRepository,
    private val notifier: ChatNotifier,
) {
    suspend operator fun invoke(roomId: String) {
        repository.markRead(roomId)
        notifier.cancel(roomId)
    }
}
