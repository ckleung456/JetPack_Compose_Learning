package com.example.feature.assistant.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.domain.assistant.AssistantMessage
import com.example.feature.assistant.R
import com.example.feature.assistant.domain.AssistantEngine
import com.example.feature.assistant.domain.AssistantSuggestion
import com.example.feature.assistant.domain.AssistantTurn
import com.example.feature.assistant.model.AssistantAction
import com.example.feature.assistant.model.AssistantState
import com.example.feature.assistant.model.ChatMessageUi
import com.example.feature.assistant.nlu.PendingParam
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The chat box. It keeps the conversation, sends each message to the [AssistantEngine], and remembers a
 * follow-up question so the next message can answer it. The conversation, open state and pending question survive
 * process death.
 */
@HiltViewModel
class AssistantViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val engine: AssistantEngine,
) : ViewModel() {
    companion object {
        private const val KEY_MESSAGES = "assistant.messages"
        private const val KEY_OPEN = "assistant.open"
        private const val KEY_PENDING = "assistant.pending"
        private const val KEY_SUGGESTIONS = "assistant.suggestions"

        internal val greeting = ChatMessageUi(id = 0L, fromUser = false, message = AssistantMessage.Resource(R.string.assistant_greeting))
    }

    private val _uiState = MutableStateFlow(
        AssistantState(
            isOpen = savedStateHandle[KEY_OPEN] ?: false,
            messages = (savedStateHandle.get<ArrayList<ChatMessageUi>>(KEY_MESSAGES) ?: arrayListOf(greeting)).toPersistentList(),
            suggestions = (savedStateHandle.get<ArrayList<AssistantSuggestion>>(KEY_SUGGESTIONS)
                ?: AssistantEngine.starterSuggestions).toPersistentList(),
        )
    )
    val uiState: StateFlow<AssistantState> = _uiState.asStateFlow()

    private var pending: PendingParam?
        get() = savedStateHandle[KEY_PENDING]
        set(value) { savedStateHandle[KEY_PENDING] = value }

    fun onAction(action: AssistantAction) {
        when (action) {
            AssistantAction.OnFabClick -> setOpen(!_uiState.value.isOpen)
            AssistantAction.OnDismiss -> setOpen(false)
            is AssistantAction.OnInputChange -> _uiState.update { it.copy(input = action.text) }
            AssistantAction.OnSend -> send()
            is AssistantAction.OnSuggestionClick -> onSuggestion(action.suggestion, action.label)
        }
    }

    private fun send() {
        val state = _uiState.value
        if (!state.canSend) return
        val text = state.input.trim()
        _uiState.update { it.copy(input = "") }
        converse(userMessage = AssistantMessage.Text(text)) { engine.handle(text, pending) }
    }

    private fun onSuggestion(suggestion: AssistantSuggestion, label: String) {
        if (_uiState.value.isThinking) return
        when (suggestion) {
            is AssistantSuggestion.SendText -> converse(AssistantMessage.Text(label)) { engine.handle(label, pending = null) }
            is AssistantSuggestion.Choose ->
                converse(AssistantMessage.Text(label)) { engine.choose(suggestion.functionId, suggestion.text) }
        }
    }

    private fun converse(userMessage: AssistantMessage, reply: suspend () -> AssistantTurn) {
        addMessages(listOf(userMessage), fromUser = true)
        _uiState.update { it.copy(isThinking = true, suggestions = emptyList<AssistantSuggestion>().toImmutableList()) }
        viewModelScope.launch {
            val turn = reply()
            pending = turn.pending
            addMessages(turn.replies, fromUser = false)
            _uiState.update { it.copy(isThinking = false, suggestions = turn.suggestions.toImmutableList()) }
            savedStateHandle[KEY_SUGGESTIONS] = ArrayList(turn.suggestions)
        }
    }

    private fun addMessages(messages: List<AssistantMessage>, fromUser: Boolean) {
        _uiState.update { state ->
            var nextId = (state.messages.maxOfOrNull { it.id } ?: 0L) + 1
            val added = messages.map { ChatMessageUi(id = nextId++, fromUser = fromUser, message = it) }
            state.copy(messages = (state.messages + added).toPersistentList())
        }
        savedStateHandle[KEY_MESSAGES] = ArrayList(_uiState.value.messages)
    }

    private fun setOpen(open: Boolean) {
        savedStateHandle[KEY_OPEN] = open
        _uiState.update { it.copy(isOpen = open) }
    }
}
