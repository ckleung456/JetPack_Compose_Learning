package com.example.feature.chat.ui.rooms

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.domain.Result
import com.example.feature.chat.R
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.ConnectionState
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.model.domain.chats.ChatRoomsAction
import com.example.feature.chat.model.domain.chats.ChatRoomsDialog
import com.example.feature.chat.model.domain.chats.ChatRoomsEvent
import com.example.feature.chat.model.domain.chats.ChatRoomsState
import com.example.feature.chat.model.domain.chats.RoomSearchState
import com.example.feature.chat.model.domain.toUi
import com.example.feature.chat.model.domain.toUiText
import com.example.feature.chat.usecase.CreateRoomUseCase
import com.example.feature.chat.usecase.DeleteRoomUseCase
import com.example.feature.chat.usecase.JoinRoomUseCase
import com.example.feature.chat.usecase.ObserveConnectionUseCase
import com.example.feature.chat.usecase.ObserveProfileUseCase
import com.example.feature.chat.usecase.ObserveRoomsUseCase
import com.example.feature.chat.usecase.SearchRoomsUseCase
import com.example.feature.chat.usecase.SetDisplayNameUseCase
import com.example.presentation.model.UiText
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

@HiltViewModel
class ChatRoomsViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val observeRooms: ObserveRoomsUseCase,
    private val observeProfile: ObserveProfileUseCase,
    private val observeConnection: ObserveConnectionUseCase,
    private val createRoom: CreateRoomUseCase,
    private val joinRoom: JoinRoomUseCase,
    private val searchRooms: SearchRoomsUseCase,
    private val deleteRoom: DeleteRoomUseCase,
    private val setDisplayName: SetDisplayNameUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(
        ChatRoomsState(
            // Restored after process death: an open search and a half-typed room name.
            search = RoomSearchState(
                isActive = savedStateHandle[KEY_SEARCH_ACTIVE] ?: false,
                query = savedStateHandle[KEY_SEARCH_QUERY] ?: "",
            ),
            dialog = savedStateHandle.get<String>(KEY_CREATE_INPUT)
                ?.let { ChatRoomsDialog.CreateRoom(it) },
        )
    )
    private var started = false
    val state: StateFlow<ChatRoomsState> = _state
        .onStart {
            if (!started) {
                started = true
                observe()
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), _state.value)

    private val _events = Channel<ChatRoomsEvent>()
    val events = _events.receiveAsFlow()

    private val searchQuery = MutableStateFlow(_state.value.search.query)

    fun onAction(action: ChatRoomsAction) {
        when (action) {
            ChatRoomsAction.OnBackClick -> send(ChatRoomsEvent.NavigateBack)
            ChatRoomsAction.OnCreateClick -> openDialog(ChatRoomsDialog.CreateRoom(input = ""))
            ChatRoomsAction.OnEditNameClick ->
                openDialog(ChatRoomsDialog.EditName(input = _state.value.displayName.orEmpty(), isRequired = false))
            is ChatRoomsAction.OnDialogInputChange -> onDialogInputChange(action.text)
            ChatRoomsAction.OnDialogConfirm -> onDialogConfirm()
            ChatRoomsAction.OnDialogDismiss -> onDialogDismiss()
            is ChatRoomsAction.OnRoomClick -> send(ChatRoomsEvent.NavigateToRoom(action.roomId))
            is ChatRoomsAction.OnRoomLongPress -> _state.update { it.copy(menuRoomId = action.roomId) }
            ChatRoomsAction.OnMenuDismiss -> _state.update { it.copy(menuRoomId = null) }
            is ChatRoomsAction.OnDeleteClick -> onDeleteClick(action.roomId)
            is ChatRoomsAction.OnSearchActiveChange -> onSearchActiveChange(action.active)
            is ChatRoomsAction.OnSearchQueryChange -> onSearchQueryChange(action.query)
            is ChatRoomsAction.OnSearchResultClick ->
                joinAndOpen(RoomSummary(roomId = action.result.roomId, roomName = action.result.roomName))
        }
    }

    @OptIn(FlowPreview::class)
    private fun observe() {
        viewModelScope.launch {
            observeRooms().collect { rooms ->
                val now = System.currentTimeMillis()
                _state.update { it.copy(rooms = rooms.map { room -> room.toUi(now) }.toImmutableList(), isLoaded = true) }
            }
        }
        viewModelScope.launch {
            observeConnection().collect { connection ->
                _state.update { it.copy(isOnline = connection == ConnectionState.CONNECTED) }
            }
        }
        viewModelScope.launch {
            observeProfile().collect { profile ->
                _state.update { current ->
                    val needsName = profile.displayName == null && current.dialog == null
                    current.copy(
                        displayName = profile.displayName,
                        dialog = if (needsName) ChatRoomsDialog.EditName(input = "", isRequired = true) else current.dialog,
                    )
                }
            }
        }
        viewModelScope.launch {
            searchQuery.debounce(SEARCH_DEBOUNCE_MS.milliseconds).distinctUntilChanged().collectLatest(::runSearch)
        }
    }

    private suspend fun runSearch(query: String) {
        if (query.isBlank()) {
            _state.update { it.copy(search = it.search.copy(isSearching = false, results = persistentListOf(), error = null)) }
            return
        }
        _state.update { it.copy(search = it.search.copy(isSearching = true, error = null)) }
        val joined = _state.value.rooms.map { it.roomId }.toSet()
        when (val result = searchRooms(query)) {
            is Result.Success -> _state.update {
                it.copy(search = it.search.copy(isSearching = false, results = result.data.map { r -> r.toUi(joined) }.toImmutableList()))
            }
            is Result.Error -> _state.update { current ->
                // Offline: still show matching rooms this device has joined.
                val local = current.rooms.filter { it.roomName.contains(query.trim(), ignoreCase = true) }
                    .map { RoomSummary(it.roomId, it.roomName).toUi(joined) }
                current.copy(
                    search = current.search.copy(
                        isSearching = false,
                        results = local.toImmutableList(),
                        error = result.error.toUiText(),
                    )
                )
            }
        }
    }

    private fun onSearchActiveChange(active: Boolean) {
        savedStateHandle[KEY_SEARCH_ACTIVE] = active
        if (!active) onSearchQueryChange("")
        _state.update { it.copy(search = if (active) it.search.copy(isActive = true) else RoomSearchState()) }
    }

    private fun onSearchQueryChange(query: String) {
        savedStateHandle[KEY_SEARCH_QUERY] = query
        searchQuery.value = query
        _state.update { it.copy(search = it.search.copy(query = query)) }
    }

    private fun openDialog(dialog: ChatRoomsDialog) {
        if (dialog is ChatRoomsDialog.CreateRoom) savedStateHandle[KEY_CREATE_INPUT] = dialog.input
        _state.update { it.copy(dialog = dialog, menuRoomId = null) }
    }

    private fun closeDialog() {
        savedStateHandle.remove<String>(KEY_CREATE_INPUT)
        _state.update { it.copy(dialog = null) }
    }

    private fun onDialogInputChange(text: String) {
        _state.update { current ->
            when (val dialog = current.dialog) {
                is ChatRoomsDialog.CreateRoom -> {
                    savedStateHandle[KEY_CREATE_INPUT] = text
                    current.copy(dialog = dialog.copy(input = text, error = null))
                }
                is ChatRoomsDialog.EditName -> current.copy(dialog = dialog.copy(input = text))
                else -> current
            }
        }
    }

    private fun onDialogDismiss() {
        val dialog = _state.value.dialog
        if (dialog is ChatRoomsDialog.CreateRoom && dialog.isSubmitting) return
        closeDialog()
        if (dialog is ChatRoomsDialog.EditName && dialog.isRequired) send(ChatRoomsEvent.NavigateBack)
    }

    private fun onDialogConfirm() {
        when (val dialog = _state.value.dialog) {
            is ChatRoomsDialog.EditName -> viewModelScope.launch {
                if (setDisplayName(dialog.input)) {
                    closeDialog()
                } else {
                    send(ChatRoomsEvent.ShowMessage(UiText.StringResource(R.string.chat_error_invalid_name)))
                }
            }
            is ChatRoomsDialog.CreateRoom -> submitCreate(dialog)
            is ChatRoomsDialog.RoomExists -> {
                closeDialog()
                joinAndOpen(dialog.room)
            }
            is ChatRoomsDialog.ConfirmDelete -> viewModelScope.launch {
                closeDialog()
                deleteRoom(dialog.roomId)
            }
            null -> Unit
        }
    }

    private fun submitCreate(dialog: ChatRoomsDialog.CreateRoom) {
        if (dialog.isSubmitting) return
        _state.update { it.copy(dialog = dialog.copy(isSubmitting = true, error = null)) }
        viewModelScope.launch {
            when (val result = createRoom(dialog.input)) {
                is Result.Success -> {
                    closeDialog()
                    send(ChatRoomsEvent.NavigateToRoom(result.data.roomId))
                }
                is Result.Error -> when (val error = result.error) {
                    is ChatError.NameTaken -> {
                        savedStateHandle.remove<String>(KEY_CREATE_INPUT)
                        _state.update { it.copy(dialog = ChatRoomsDialog.RoomExists(error.room)) }
                    }
                    else -> _state.update {
                        it.copy(dialog = dialog.copy(isSubmitting = false, error = error.toUiText()))
                    }
                }
            }
        }
    }

    private fun onDeleteClick(roomId: String) {
        val room = _state.value.rooms.firstOrNull { it.roomId == roomId } ?: return
        openDialog(ChatRoomsDialog.ConfirmDelete(roomId = room.roomId, roomName = room.roomName))
    }

    private fun joinAndOpen(room: RoomSummary) {
        viewModelScope.launch {
            joinRoom(room)
            onSearchActiveChange(false)
            send(ChatRoomsEvent.NavigateToRoom(room.roomId))
        }
    }

    private fun send(event: ChatRoomsEvent) {
        viewModelScope.launch { _events.send(event) }
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 300L
        const val KEY_SEARCH_ACTIVE = "chatRooms.searchActive"
        const val KEY_SEARCH_QUERY = "chatRooms.searchQuery"
        const val KEY_CREATE_INPUT = "chatRooms.createInput"
    }
}
