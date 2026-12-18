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
 * A room's messages ([invoke]'s input is its id), newest first, as bubbles: with their time, and the sender's name
 * on the first of a run of messages from someone else.
 */
@ViewModelScoped
class ObserveMessagesUseCase @Inject constructor(
    private val repository: ChatRepository,
    private val clock: ChatClock,
) : FlowUseCase<String, List<ChatMessage>, ImmutableList<ChatMessageUi>>() {

    override suspend fun flowWork(input: String): Flow<List<ChatMessage>> = repository.observeMessages(input)

    override suspend fun onSucceedDataHandling(intermediate: List<ChatMessage>) =
        UseCaseOutputWithStatus.Success(intermediate.toUi(clock.now()).toImmutableList())
}
