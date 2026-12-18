package com.example.feature.chat.usecase

import com.example.feature.chat.module.domain.ChatRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/** Unread messages across all joined rooms; drives the chat button's badge. */
class ObserveTotalUnreadUseCase @Inject constructor(private val repository: ChatRepository) {
    operator fun invoke(): Flow<Int> = repository.observeTotalUnread()
}
