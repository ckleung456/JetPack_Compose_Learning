package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.domain.ChatMessage
import com.example.feature.chat.model.domain.ChatMessageUi
import com.example.feature.chat.model.domain.toUi
import com.example.feature.chat.module.domain.ChatClock
import com.example.feature.chat.module.domain.ChatRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/**
 * A room's newest messages ([Input.limit] of them), newest first, as bubbles: with their time, and the sender's name
 * on the first of a run of messages from someone else.
 */
@ViewModelScoped
class ObserveMessagesUseCase @Inject constructor(
    private val repository: ChatRepository,
    private val clock: ChatClock,
) : FlowUseCase<ObserveMessagesUseCase.Input, List<ChatMessage>, ImmutableList<ChatMessageUi>>() {

    data class Input(val roomId: String, val limit: Int)

    override suspend fun flowWork(input: Input): Flow<List<ChatMessage>> =
        repository.observeMessages(input.roomId, input.limit)

    override suspend fun onSucceedDataHandling(intermediate: List<ChatMessage>) =
        UseCaseOutputWithStatus.Success(intermediate.toUi(clock.now()).toImmutableList())
}
