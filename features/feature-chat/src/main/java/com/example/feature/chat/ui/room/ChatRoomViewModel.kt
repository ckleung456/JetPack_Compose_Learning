package com.example.feature.chat.ui.room

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.domain.ChatMessageUi
import com.example.feature.chat.model.domain.chatroom.ChatRoomAction
import com.example.feature.chat.model.domain.chatroom.ChatRoomEvent
import com.example.feature.chat.model.domain.chatroom.ChatRoomState
import com.example.feature.chat.model.domain.toChatUiText
import com.example.feature.chat.usecase.MarkRoomReadUseCase
import com.example.feature.chat.usecase.ObserveConnectionUseCase
import com.example.feature.chat.usecase.ObserveMessagesUseCase
import com.example.feature.chat.usecase.ObserveRoomUseCase
import com.example.feature.chat.usecase.ResendMessageUseCase
import com.example.feature.chat.usecase.SendMessageUseCase
import com.example.feature.chat.usecase.awaitOutcome
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel(assistedFactory = ChatRoomViewModel.Factory::class)
class ChatRoomViewModel @AssistedInject constructor(
    @Assisted private val roomId: String,
    private val savedStateHandle: SavedStateHandle,
    private val observeRoomUseCase: ObserveRoomUseCase,
    private val observeMessagesUseCase: ObserveMessagesUseCase,
    private val connectionUseCase: ObserveConnectionUseCase,
    private val sendMessageUseCase: SendMessageUseCase,
    private val resendMessageUseCase: ResendMessageUseCase,
    private val markRoomReadUseCase: MarkRoomReadUseCase,
) : ViewModel() {

    companion object {
        private const val KEY_INPUT = "chatRoom.input"
    }

    @AssistedFactory
    interface Factory {
        fun create(roomId: String): ChatRoomViewModel
    }

    private val _state = MutableStateFlow(ChatRoomState(input = savedStateHandle[KEY_INPUT] ?: ""))
    private var started = false
    val state: StateFlow<ChatRoomState> = _state
        .onStart {
            if (!started) {
                started = true
                observe()
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), _state.value)

    private val _events = Channel<ChatRoomEvent>()
    val events = _events.receiveAsFlow()

    private val isVisible = MutableStateFlow(false)

    fun onAction(action: ChatRoomAction) {
        when (action) {
            ChatRoomAction.OnBackClick -> send(ChatRoomEvent.NavigateBack)
            is ChatRoomAction.OnInputChange -> {
                savedStateHandle[KEY_INPUT] = action.text
                _state.update { it.copy(input = action.text) }
            }

            ChatRoomAction.OnSend -> onSend()
            // A failed resend leaves the message marked failed, with its resend button; nothing else to show.
            is ChatRoomAction.OnResend -> viewModelScope.launch {
                resendMessageUseCase(action.messageId).awaitOutcome()
            }

            is ChatRoomAction.OnVisibilityChange -> isVisible.value = action.visible
        }
    }

    private fun observe() {
        viewModelScope.launch {
            observeRoomUseCase(roomId).collect { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Progress -> Unit
                    is UseCaseOutputWithStatus.Success -> _state.update {
                        it.copy(roomName = output.result)
                    }
                    // Not on this device any more (deleted, or a stale notification): say so and leave.
                    is UseCaseOutputWithStatus.Failed -> {
                        send(ChatRoomEvent.ShowMessage(output.error.toChatUiText()))
                        send(ChatRoomEvent.NavigateBack)
                    }
                }
            }
        }
        viewModelScope.launch {
            observeMessagesUseCase(roomId).collect { output ->
                if (output is UseCaseOutputWithStatus.Success) _state.update { it.copy(messages = output.result) }
            }
        }
        viewModelScope.launch {
            connectionUseCase(Unit).collect { output ->
                if (output is UseCaseOutputWithStatus.Success) _state.update { it.copy(isOnline = output.result) }
            }
        }
        // Read whatever is on screen: on becoming visible and whenever a message arrives while visible.
        viewModelScope.launch {
            val newestMessageId = observeMessagesUseCase(roomId)
                .filterIsInstance<UseCaseOutputWithStatus.Success<ImmutableList<ChatMessageUi>>>()
                .map {
                    it.result.firstOrNull()?.id
                }
            combine(isVisible, newestMessageId) { visible, newest ->
                visible to newest
            }
                .collect { (visible, _) ->
                    if (visible) markRoomReadUseCase(roomId).awaitOutcome()
                }
        }
    }

    private fun onSend() {
        val text = _state.value.input
        if (text.isBlank()) return
        savedStateHandle[KEY_INPUT] = ""
        _state.update { it.copy(input = "") }
        // A failed send stays in the list, marked failed with a resend button; nothing else to report here.
        viewModelScope.launch {
            sendMessageUseCase(
                SendMessageUseCase.Input(
                    roomId,
                    text
                )
            ).awaitOutcome()
        }
    }

    private fun send(event: ChatRoomEvent) {
        viewModelScope.launch { _events.send(event) }
    }
}
