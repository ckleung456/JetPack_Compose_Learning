package com.example.feature.chat.ui.rooms

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.RoomPending
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.model.domain.chats.ChatRoomsAction
import com.example.feature.chat.model.domain.chats.ChatRoomsDialog
import com.example.feature.chat.model.domain.chats.ChatRoomsEvent
import com.example.feature.chat.model.domain.chats.ChatRoomsState
import com.example.feature.chat.model.domain.chats.RoomSearchState
import com.example.feature.chat.model.domain.toChatUiText
import com.example.feature.chat.model.domain.toRoomChangeUiText
import com.example.feature.chat.usecase.AskNotificationPermissionOnceUseCase
import com.example.feature.chat.usecase.CreateRoomUseCase
import com.example.feature.chat.usecase.DeleteRoomUseCase
import com.example.feature.chat.usecase.JoinRoomUseCase
import com.example.feature.chat.usecase.ObserveConnectionUseCase
import com.example.feature.chat.usecase.ObserveChatAccountUseCase
import com.example.feature.chat.usecase.ObserveRoomsUseCase
import com.example.feature.chat.usecase.RetryRoomUseCase
import com.example.feature.chat.usecase.SearchRoomsUseCase
import com.example.feature.chat.usecase.SetDisplayNameUseCase
import com.example.feature.chat.usecase.SignOutUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentSet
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
    private val observeRoomsUseCase: ObserveRoomsUseCase,
    private val observeAccountUseCase: ObserveChatAccountUseCase,
    private val connectionUseCase: ObserveConnectionUseCase,
    private val createRoomUseCase: CreateRoomUseCase,
    private val joinRoomUseCase: JoinRoomUseCase,
    private val searchRoomsUseCase: SearchRoomsUseCase,
    private val deleteRoomUseCase: DeleteRoomUseCase,
    private val retryRoomUseCase: RetryRoomUseCase,
    private val displayNameUseCase: SetDisplayNameUseCase,
    private val signOutUseCase: SignOutUseCase,
    private val permissionOnceUseCase: AskNotificationPermissionOnceUseCase,
) : ViewModel() {

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 300L
        private const val KEY_SEARCH_ACTIVE = "chatRooms.searchActive"
        private const val KEY_SEARCH_QUERY = "chatRooms.searchQuery"
        private const val KEY_CREATE_INPUT = "chatRooms.createInput"
    }

    private val _state = MutableStateFlow(
        ChatRoomsState(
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
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = _state.value
        )

    private val _events = Channel<ChatRoomsEvent>()
    val events = _events.receiveAsFlow()

    private val searchQuery = MutableStateFlow(
        _state.value.search.query
    )

    fun onAction(action: ChatRoomsAction) {
        when (action) {
            ChatRoomsAction.OnBackClick -> send(ChatRoomsEvent.NavigateBack)
            ChatRoomsAction.OnCreateClick -> openDialog(ChatRoomsDialog.CreateRoom(input = ""))
            ChatRoomsAction.OnAccountMenuClick -> _state.update { it.copy(isAccountMenuOpen = true) }
            ChatRoomsAction.OnAccountMenuDismiss -> _state.update { it.copy(isAccountMenuOpen = false) }
            ChatRoomsAction.OnEditNameClick -> openDialog(ChatRoomsDialog.EditName(input = _state.value.displayName))
            is ChatRoomsAction.OnSignOutClick ->
                if (_state.value.canSignOut) openDialog(ChatRoomsDialog.ConfirmSignOut(everywhere = action.everywhere))

            is ChatRoomsAction.OnDialogInputChange -> onDialogInputChange(action.text)
            ChatRoomsAction.OnDialogConfirm -> onDialogConfirm()
            ChatRoomsAction.OnDialogDismiss -> onDialogDismiss()
            is ChatRoomsAction.OnRoomClick -> onRoomClick(action.roomId)
            is ChatRoomsAction.OnRoomLongPress -> _state.update { it.copy(menuRoomId = action.roomId) }
            ChatRoomsAction.OnMenuDismiss -> _state.update { it.copy(menuRoomId = null) }
            is ChatRoomsAction.OnDeleteClick -> onDeleteClick(action.roomId)
            is ChatRoomsAction.OnRetryClick -> retry(action.roomId, openWhenJoined = false)
            is ChatRoomsAction.OnSearchActiveChange -> onSearchActiveChange(action.active)
            is ChatRoomsAction.OnSearchQueryChange -> onSearchQueryChange(action.query)
            is ChatRoomsAction.OnSearchResultClick ->
                joinAndOpen(
                    RoomSummary(
                        roomId = action.result.roomId,
                        roomName = action.result.roomName
                    )
                )
        }
    }

    @OptIn(FlowPreview::class)
    private fun observe() {
        viewModelScope.launch {
            observeRoomsUseCase(Unit).collect { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Progress -> Unit
                    is UseCaseOutputWithStatus.Success -> _state.update {
                        it.copy(
                            rooms = output.result,
                            isLoaded = true
                        )
                    }

                    is UseCaseOutputWithStatus.Failed -> {
                        _state.update {
                            it.copy(isLoaded = true)
                        }
                        send(
                            event = ChatRoomsEvent.ShowMessage(output.error.toChatUiText())
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            connectionUseCase(Unit).collect { output ->
                if (output is UseCaseOutputWithStatus.Success) {
                    _state.update {
                        it.copy(
                            isOnline = output.result.isOnline,
                            isInsecure = output.result.isInsecure
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            observeAccountUseCase(Unit).collect { output ->
                if (output !is UseCaseOutputWithStatus.Success) return@collect
                val account = output.result
                _state.update { current ->
                    current.copy(
                        displayName = account.displayName,
                        canSignOut = account.canSignOut,
                        // Without the server, chat needs a name first (the use case decides); with it, the account has one.
                        dialog = when {
                            account.needsName && current.dialog !is ChatRoomsDialog.EditName ->
                                ChatRoomsDialog.EditName(input = "", isRequired = true)

                            !account.needsName && (current.dialog as? ChatRoomsDialog.EditName)?.isRequired == true -> null
                            else -> current.dialog
                        },
                    )
                }
            }
        }
        viewModelScope.launch {
            permissionOnceUseCase(Unit).collect { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Progress -> Unit
                    is UseCaseOutputWithStatus.Success ->
                        if (output.result) send(ChatRoomsEvent.RequestNotificationPermission)
                    // Not asking is the safe side: the system settings can still turn notifications on.
                    is UseCaseOutputWithStatus.Failed -> Unit
                }
            }
        }
        viewModelScope.launch {
            searchQuery.debounce(SEARCH_DEBOUNCE_MS.milliseconds).distinctUntilChanged()
                .collectLatest(::runSearch)
        }
    }

    private suspend fun runSearch(query: String) {
        searchRoomsUseCase(query).collect { output ->
            _state.update { current ->
                val search = current.search
                current.copy(
                    search = when (output) {
                        // A blank query finds nothing at once; no spinner for it.
                        is UseCaseOutputWithStatus.Progress -> search.copy(
                            isSearching = query.isNotBlank(),
                            error = null
                        )
                        // Offline, the result holds the matching joined rooms and says why the rest are missing.
                        is UseCaseOutputWithStatus.Success ->
                            search.copy(
                                isSearching = false,
                                results = output.result.results,
                                error = output.result.error
                            )

                        is UseCaseOutputWithStatus.Failed ->
                            search.copy(
                                isSearching = false,
                                results = persistentListOf(),
                                error = output.error.toChatUiText()
                            )
                    }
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
        _state.update { it.copy(dialog = dialog, menuRoomId = null, isAccountMenuOpen = false) }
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

                is ChatRoomsDialog.EditName -> if (dialog.isSubmitting) current else current.copy(
                    dialog = dialog.copy(input = text)
                )

                else -> current
            }
        }
    }

    private fun onDialogDismiss() {
        val dialog = _state.value.dialog
        // Chat can't be used without a name: dismissing the required prompt leaves chat.
        if (dialog is ChatRoomsDialog.EditName && dialog.isRequired) {
            if (!dialog.isSubmitting) send(ChatRoomsEvent.NavigateBack)
            return
        }
        val busy = when (dialog) {
            is ChatRoomsDialog.CreateRoom -> dialog.isSubmitting
            is ChatRoomsDialog.EditName -> dialog.isSubmitting
            is ChatRoomsDialog.ConfirmSignOut -> dialog.isSubmitting
            is ChatRoomsDialog.ConfirmDelete -> dialog.isSubmitting
            else -> false
        }
        if (!busy) closeDialog()
    }

    private fun onDialogConfirm() {
        when (val dialog = _state.value.dialog) {
            is ChatRoomsDialog.EditName -> submitName(dialog)
            is ChatRoomsDialog.ConfirmSignOut -> submitSignOut(dialog)
            is ChatRoomsDialog.CreateRoom -> submitCreate(dialog)
            is ChatRoomsDialog.RoomExists -> {
                closeDialog()
                joinAndOpen(dialog.room)
            }

            is ChatRoomsDialog.ConfirmDelete -> submitDelete(dialog)
            null -> Unit
        }
    }

    /** The dialog stays open, busy, until the server confirms the leave; one that doesn't finish leaves the room pending. */
    private fun submitDelete(dialog: ChatRoomsDialog.ConfirmDelete) {
        if (dialog.isSubmitting || dialog.roomId in _state.value.busyRoomIds) return
        viewModelScope.launch {
            deleteRoomUseCase(dialog.roomId).collect { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Progress -> {
                        setBusy(dialog.roomId, true)
                        _state.update { it.copy(dialog = dialog.copy(isSubmitting = true)) }
                    }

                    is UseCaseOutputWithStatus.Success -> {
                        setBusy(dialog.roomId, false)
                        closeDialog()
                    }

                    is UseCaseOutputWithStatus.Failed -> {
                        setBusy(dialog.roomId, false)
                        closeDialog()
                        send(
                            ChatRoomsEvent.ShowMessage(
                                output.error.toRoomChangeUiText(
                                    dialog.roomName,
                                    isJoin = false
                                )
                            )
                        )
                    }
                }
            }
        }
    }

    private fun submitName(dialog: ChatRoomsDialog.EditName) {
        if (dialog.isSubmitting) return
        viewModelScope.launch {
            displayNameUseCase(dialog.input).collect { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Progress ->
                        _state.update { it.copy(dialog = dialog.copy(isSubmitting = true)) }

                    is UseCaseOutputWithStatus.Success -> closeDialog()
                    is UseCaseOutputWithStatus.Failed -> {
                        _state.update { it.copy(dialog = dialog.copy(isSubmitting = false)) }
                        send(ChatRoomsEvent.ShowMessage(output.error.toChatUiText()))
                    }
                }
            }
        }
    }

    /**
     * On success the session ends and the app shell replaces chat with the sign-in screen, so nothing navigates here.
     * Signing out of all devices can fail (it needs the server); this device's sign out always succeeds.
     */
    private fun submitSignOut(dialog: ChatRoomsDialog.ConfirmSignOut) {
        if (dialog.isSubmitting) return
        viewModelScope.launch {
            signOutUseCase(dialog.everywhere).collect { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Progress ->
                        _state.update { it.copy(dialog = dialog.copy(isSubmitting = true)) }

                    is UseCaseOutputWithStatus.Success -> closeDialog()
                    is UseCaseOutputWithStatus.Failed -> {
                        _state.update { it.copy(dialog = dialog.copy(isSubmitting = false)) }
                        send(ChatRoomsEvent.ShowMessage(output.error.toChatUiText()))
                    }
                }
            }
        }
    }

    private fun submitCreate(dialog: ChatRoomsDialog.CreateRoom) {
        if (dialog.isSubmitting) return
        viewModelScope.launch {
            createRoomUseCase(dialog.input).collect { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Progress ->
                        _state.update {
                            it.copy(
                                dialog = dialog.copy(
                                    isSubmitting = true,
                                    error = null
                                )
                            )
                        }

                    is UseCaseOutputWithStatus.Success -> {
                        closeDialog()
                        send(ChatRoomsEvent.NavigateToRoom(output.result.roomId))
                    }

                    is UseCaseOutputWithStatus.Failed -> when (val error = output.error) {
                        // The name is used: offer to join that room instead.
                        is ChatError.NameTaken -> {
                            savedStateHandle.remove<String>(KEY_CREATE_INPUT)
                            _state.update { it.copy(dialog = ChatRoomsDialog.RoomExists(error.room)) }
                        }

                        else -> _state.update {
                            it.copy(
                                dialog = dialog.copy(
                                    isSubmitting = false,
                                    error = error.toChatUiText()
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    private fun onDeleteClick(roomId: String) {
        val room = _state.value.rooms.firstOrNull { it.roomId == roomId } ?: return
        openDialog(ChatRoomsDialog.ConfirmDelete(roomId = room.roomId, roomName = room.roomName))
    }

    /** Opens the room once the server confirms the join; one that doesn't finish leaves the room pending in the list. */
    private fun joinAndOpen(room: RoomSummary) {
        if (room.roomId in _state.value.busyRoomIds) return // a second tap while the first join is on its way
        viewModelScope.launch {
            joinRoomUseCase(room).collect { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Progress -> setBusy(room.roomId, true)
                    is UseCaseOutputWithStatus.Success -> {
                        setBusy(room.roomId, false)
                        onSearchActiveChange(false)
                        send(ChatRoomsEvent.NavigateToRoom(output.result))
                    }

                    is UseCaseOutputWithStatus.Failed -> {
                        setBusy(room.roomId, false)
                        send(
                            ChatRoomsEvent.ShowMessage(
                                output.error.toRoomChangeUiText(
                                    room.roomName,
                                    isJoin = true
                                )
                            )
                        )
                    }
                }
            }
        }
    }

    /** A room whose join is pending can't be opened yet: tapping it retries the join, and opens it once joined. */
    private fun onRoomClick(roomId: String) {
        val room = _state.value.rooms.firstOrNull { it.roomId == roomId }
        if (room?.pending == RoomPending.JOIN) retry(roomId, openWhenJoined = true)
        else send(ChatRoomsEvent.NavigateToRoom(roomId))
    }

    private fun retry(roomId: String, openWhenJoined: Boolean) {
        if (roomId in _state.value.busyRoomIds) return
        val roomName = _state.value.rooms.firstOrNull { it.roomId == roomId }?.roomName ?: roomId
        viewModelScope.launch {
            retryRoomUseCase(roomId).collect { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Progress -> setBusy(roomId, true)
                    is UseCaseOutputWithStatus.Success -> {
                        setBusy(roomId, false)
                        if (openWhenJoined && output.result == RoomPending.JOIN) send(
                            ChatRoomsEvent.NavigateToRoom(
                                roomId
                            )
                        )
                    }

                    is UseCaseOutputWithStatus.Failed -> {
                        setBusy(roomId, false)
                        val isJoin =
                            _state.value.rooms.firstOrNull { it.roomId == roomId }?.pending != RoomPending.LEAVE
                        send(
                            ChatRoomsEvent.ShowMessage(
                                output.error.toRoomChangeUiText(
                                    roomName,
                                    isJoin
                                )
                            )
                        )
                    }
                }
            }
        }
    }

    private fun setBusy(roomId: String, busy: Boolean) {
        _state.update { current ->
            val ids = if (busy) current.busyRoomIds + roomId else current.busyRoomIds - roomId
            current.copy(busyRoomIds = ids.toPersistentSet())
        }
    }

    private fun send(event: ChatRoomsEvent) {
        viewModelScope.launch { _events.send(event) }
    }
}
