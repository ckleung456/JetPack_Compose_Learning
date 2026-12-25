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
import com.example.feature.chat.module.domain.ChatRepository
import com.example.feature.chat.usecase.FocusRoomUseCase
import com.example.feature.chat.usecase.LoadOlderMessagesUseCase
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flatMapLatest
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
    private val focusRoomUseCase: FocusRoomUseCase,
    private val loadOlderMessagesUseCase: LoadOlderMessagesUseCase,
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

    /** How many of the newest messages are shown. Grows a page at a time as the list is scrolled to the top. */
    private val window = MutableStateFlow(ChatRepository.PAGE_SIZE)

    /** The window the shown messages were read with. */
    private var shownWindow = 0

    /** The window grew because the top was reached; if that shows nothing more, the local cache is used up. */
    private var grewForOlder = false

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

            is ChatRoomAction.OnVisibilityChange -> {
                isVisible.value = action.visible
                viewModelScope.launch {
                    focusRoomUseCase(FocusRoomUseCase.Input(roomId, action.visible)).awaitOutcome()
                }
            }

            ChatRoomAction.OnReachedOldest -> onReachedOldest()
        }
    }

    private fun onReachedOldest() {
        val current = _state.value
        if (current.loadingOlder) return
        // A full window: the device may have more, shown at once without asking the server.
        if (current.messages.size >= window.value) {
            grewForOlder = true
            window.update { it + ChatRepository.PAGE_SIZE }
        } else {
            loadOlder()
        }
    }

    /** Offline or nothing left out: nothing to load, and nothing to report. */
    private fun loadOlder() {
        // Room for the server's page on top of what is shown, or it would push the shown oldest out again.
        window.update { maxOf(it, _state.value.messages.size + ChatRepository.PAGE_SIZE) }
        _state.update { it.copy(loadingOlder = true) }
        viewModelScope.launch {
            try {
                loadOlderMessagesUseCase(roomId).awaitOutcome()
            } finally {
                _state.update { it.copy(loadingOlder = false) }
            }
        }
    }

    private fun onMessages(limit: Int, messages: ImmutableList<ChatMessageUi>) {
        val shown = _state.value.messages
        if (limit == shownWindow && messages.size >= limit) {
            // New messages at the bottom pushed the oldest out of a full window: widen it instead of dropping them
            // from the top of the list, and show the wider read.
            val added = shown.firstOrNull()?.let { newest -> messages.indexOfFirst { it.id == newest.id } } ?: -1
            if (added > 0) {
                window.update { it + added }
                return
            }
        }
        shownWindow = limit
        _state.update { it.copy(messages = messages) }
        if (grewForOlder) {
            grewForOlder = false
            // The device had exactly a window's worth. The list didn't grow, so the screen won't ask again: ask now.
            if (messages.size <= shown.size) loadOlder()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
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
            window.flatMapLatest { limit ->
                observeMessagesUseCase(ObserveMessagesUseCase.Input(roomId, limit))
                    .filterIsInstance<UseCaseOutputWithStatus.Success<ImmutableList<ChatMessageUi>>>()
                    .map { limit to it.result }
            }.collect { (limit, messages) -> onMessages(limit, messages) }
        }
        viewModelScope.launch {
            connectionUseCase(Unit).collect { output ->
                if (output is UseCaseOutputWithStatus.Success) _state.update { it.copy(isOnline = output.result) }
            }
        }
        // Read whatever is on screen: on becoming visible and whenever a message arrives while visible.
        viewModelScope.launch {
            val newestMessageId = observeMessagesUseCase(ObserveMessagesUseCase.Input(roomId, limit = 1))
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
