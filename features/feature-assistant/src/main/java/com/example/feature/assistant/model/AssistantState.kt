package com.example.feature.assistant.model

import androidx.compose.runtime.Immutable
import com.example.domain.assistant.AssistantMessage
import com.example.feature.assistant.domain.AssistantSuggestion
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import java.io.Serializable

/** One chat bubble. */
@Immutable
data class ChatMessageUi(
    val id: Long,
    val fromUser: Boolean,
    val message: AssistantMessage,
) : Serializable

@Immutable
data class AssistantState(
    val isOpen: Boolean = false,
    val input: String = "",
    val messages: ImmutableList<ChatMessageUi> = persistentListOf(),
    val suggestions: ImmutableList<AssistantSuggestion> = persistentListOf(),
    val isThinking: Boolean = false,
) {
    val canSend: Boolean get() = input.isNotBlank() && !isThinking
}

sealed interface AssistantAction {
    data object OnFabClick : AssistantAction
    data object OnDismiss : AssistantAction
    data class OnInputChange(val text: String) : AssistantAction
    data object OnSend : AssistantAction
    data class OnSuggestionClick(val suggestion: AssistantSuggestion, val label: String) : AssistantAction
}
