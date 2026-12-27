package com.example.feature.chat.ui.rooms

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.feature.chat.R
import com.example.feature.chat.ui.components.ChatRoomsDialogHost
import com.example.feature.chat.model.domain.tests.ChatTestTags
import com.example.feature.chat.model.domain.ChatRoomUi
import com.example.feature.chat.model.domain.RoomPending
import com.example.feature.chat.model.domain.RoomResultUi
import com.example.feature.chat.model.domain.chats.ChatRoomsAction
import com.example.feature.chat.model.domain.chats.ChatRoomsEvent
import com.example.feature.chat.model.domain.chats.ChatRoomsState
import com.example.feature.chat.model.domain.chats.RoomSearchState
import com.example.presentation.AppTopBar
import com.example.presentation.SearchBarWithLoading
import com.example.shared.lib.ObserveAsEvents
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch

@Composable
fun ChatRoomsRoot(
    onBack: () -> Unit,
    onOpenRoom: (roomId: String) -> Unit,
    viewModel: ChatRoomsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    ObserveAsEvents(viewModel.events) { event ->
        when (event) {
            is ChatRoomsEvent.NavigateToRoom -> onOpenRoom(event.roomId)
            ChatRoomsEvent.NavigateBack -> onBack()
            is ChatRoomsEvent.ShowMessage -> scope.launch {
                snackbarHostState.showSnackbar(event.message.asString(context))
            }

            ChatRoomsEvent.RequestNotificationPermission ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
        }
    }
    ChatRoomsScreen(
        state = state,
        onAction = viewModel::onAction,
        snackbarHostState = snackbarHostState
    )
}

@Composable
fun ChatRoomsScreen(
    state: ChatRoomsState,
    onAction: (ChatRoomsAction) -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            AppTopBar(
                title = stringResource(R.string.chat_rooms_title),
                onBackClick = { onAction(ChatRoomsAction.OnBackClick) },
                actions = {
                    IconButton(
                        onClick = { onAction(ChatRoomsAction.OnSearchActiveChange(!state.search.isActive)) },
                        modifier = Modifier.testTag(ChatTestTags.SEARCH),
                    ) {
                        Icon(
                            Icons.Outlined.Search,
                            contentDescription = stringResource(R.string.chat_search_rooms)
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { onAction(ChatRoomsAction.OnAccountMenuClick) },
                            modifier = Modifier.testTag(ChatTestTags.ACCOUNT_MENU),
                        ) {
                            Icon(
                                Icons.Outlined.Person,
                                contentDescription = stringResource(R.string.chat_account_menu)
                            )
                        }
                        DropdownMenu(
                            expanded = state.isAccountMenuOpen,
                            onDismissRequest = { onAction(ChatRoomsAction.OnAccountMenuDismiss) },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.chat_edit_name)) },
                                onClick = { onAction(ChatRoomsAction.OnEditNameClick) },
                                modifier = Modifier.testTag(ChatTestTags.EDIT_NAME),
                            )
                            if (state.canSignOut) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.chat_sign_out)) },
                                    onClick = { onAction(ChatRoomsAction.OnSignOutClick(everywhere = false)) },
                                    modifier = Modifier.testTag(ChatTestTags.SIGN_OUT),
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.chat_sign_out_everywhere)) },
                                    onClick = { onAction(ChatRoomsAction.OnSignOutClick(everywhere = true)) },
                                    modifier = Modifier.testTag(ChatTestTags.SIGN_OUT_EVERYWHERE),
                                )
                            }
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            if (!state.search.isActive) {
                ExtendedFloatingActionButton(
                    onClick = { onAction(ChatRoomsAction.OnCreateClick) },
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.chat_new_room)) },
                    modifier = Modifier.testTag(ChatTestTags.CREATE_ROOM),
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (!state.isOnline) OfflineBanner(insecure = state.isInsecure)
            if (state.search.isActive) {
                SearchContent(
                    state = state.search,
                    busyRoomIds = state.busyRoomIds,
                    onAction = onAction
                )
            } else {
                RoomList(state = state, onAction = onAction)
            }
        }
    }

    state.dialog?.let { dialog ->
        ChatRoomsDialogHost(
            dialog = dialog,
            onInputChange = { onAction(ChatRoomsAction.OnDialogInputChange(it)) },
            onConfirm = { onAction(ChatRoomsAction.OnDialogConfirm) },
            onDismiss = { onAction(ChatRoomsAction.OnDialogDismiss) },
        )
    }
}

@Composable
internal fun OfflineBanner(modifier: Modifier = Modifier, insecure: Boolean = false) {
    Text(
        text = stringResource(if (insecure) R.string.chat_insecure_banner else R.string.chat_offline_banner),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onErrorContainer,
        textAlign = TextAlign.Center,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag(ChatTestTags.OFFLINE_BANNER),
    )
}

@Composable
private fun RoomList(state: ChatRoomsState, onAction: (ChatRoomsAction) -> Unit) {
    if (state.isLoaded && state.rooms.isEmpty()) {
        EmptyMessage(stringResource(R.string.chat_no_rooms))
        return
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag(ChatTestTags.ROOM_LIST),
        contentPadding = PaddingValues(bottom = 88.dp), // clear the FAB
    ) {
        items(items = state.rooms, key = { it.roomId }) { room ->
            RoomRow(
                room = room,
                isMenuOpen = state.menuRoomId == room.roomId,
                isBusy = room.isUpdating || room.roomId in state.busyRoomIds,
                onAction = onAction,
                modifier = Modifier.animateItem(),
            )
            HorizontalDivider()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RoomRow(
    room: ChatRoomUi,
    isMenuOpen: Boolean,
    isBusy: Boolean,
    onAction: (ChatRoomsAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val longPressLabel = stringResource(R.string.chat_room_options)
    Box(modifier = modifier) {
        ListItem(
            headlineContent = {
                Text(
                    room.roomName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            supportingContent = {
                when (room.pending) {
                    null -> Text(
                        text = room.preview ?: stringResource(R.string.chat_no_messages_yet),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    else -> Text(
                        text = stringResource(
                            if (room.pending == RoomPending.JOIN) R.string.chat_room_join_pending
                            else R.string.chat_room_leave_pending
                        ),
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        modifier = Modifier.testTag(ChatTestTags.roomPending(room.roomId)),
                    )
                }
            },
            trailingContent = {
                when {
                    isBusy -> CircularProgressIndicator(
                        modifier = Modifier
                            .size(20.dp)
                            .testTag(ChatTestTags.roomBusy(room.roomId)),
                        strokeWidth = 2.dp,
                    )

                    room.pending != null -> {
                        val retryLabel = stringResource(R.string.chat_retry_room, room.roomName)
                        TextButton(
                            onClick = { onAction(ChatRoomsAction.OnRetryClick(room.roomId)) },
                            modifier = Modifier
                                .testTag(ChatTestTags.roomRetry(room.roomId))
                                .semantics { contentDescription = retryLabel },
                        ) { Text(stringResource(R.string.chat_retry)) }
                    }

                    else -> Column(horizontalAlignment = Alignment.End) {
                        Text(room.timeLabel, style = MaterialTheme.typography.labelSmall)
                        if (room.unreadCount > 0) {
                            Badge { Text(if (room.unreadCount > 99) "99+" else room.unreadCount.toString()) }
                        }
                    }
                }
            },
            modifier = Modifier
                .combinedClickable(
                    enabled = !isBusy,
                    onClick = { onAction(ChatRoomsAction.OnRoomClick(room.roomId)) },
                    onLongClick = { onAction(ChatRoomsAction.OnRoomLongPress(room.roomId)) },
                    onLongClickLabel = longPressLabel,
                )
                .testTag(ChatTestTags.room(room.roomId)),
        )
        DropdownMenu(
            expanded = isMenuOpen,
            onDismissRequest = { onAction(ChatRoomsAction.OnMenuDismiss) }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_delete)) },
                leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                onClick = { onAction(ChatRoomsAction.OnDeleteClick(room.roomId)) },
                modifier = Modifier.testTag(ChatTestTags.DELETE_MENU_ITEM),
            )
        }
    }
}

@Composable
private fun SearchContent(
    state: RoomSearchState,
    busyRoomIds: Set<String>,
    onAction: (ChatRoomsAction) -> Unit
) {
    // Opening search goes straight to typing.
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    Column(modifier = Modifier.fillMaxSize()) {
        SearchBarWithLoading(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .focusRequester(focusRequester),
            query = state.query,
            onQueryChange = { onAction(ChatRoomsAction.OnSearchQueryChange(it)) },
            onClearClick = { onAction(ChatRoomsAction.OnSearchQueryChange("")) },
            placeholder = stringResource(R.string.chat_search_placeholder),
            isLoading = state.isSearching,
        )
        state.error?.let {
            Text(
                text = it.asString(),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        if (state.query.isNotBlank() && !state.isSearching && state.results.isEmpty()) {
            EmptyMessage(stringResource(R.string.chat_search_no_results))
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(items = state.results, key = { it.roomId }) { result ->
                SearchResultRow(
                    result = result,
                    isBusy = result.roomId in busyRoomIds,
                    onClick = { onAction(ChatRoomsAction.OnSearchResultClick(result)) },
                )
            }
        }
    }
}

@Composable
private fun SearchResultRow(result: RoomResultUi, isBusy: Boolean, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(result.roomName) },
        trailingContent = {
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(20.dp)
                        .testTag(ChatTestTags.roomBusy(result.roomId)),
                    strokeWidth = 2.dp,
                )
            } else {
                Text(
                    text = stringResource(if (result.isJoined) R.string.chat_open_room else R.string.chat_join),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        },
        modifier = Modifier
            .combinedClickable(enabled = !isBusy, onClick = onClick)
            .testTag(ChatTestTags.searchResult(result.roomId)),
    )
}

@Composable
private fun EmptyMessage(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(32.dp), contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Preview
@Composable
private fun ChatRoomsScreenPreview() {
    MaterialTheme {
        ChatRoomsScreen(
            state = ChatRoomsState(
                isLoaded = true,
                isOnline = true,
                displayName = "Sam",
                rooms = persistentListOf(
                    ChatRoomUi("hiking", "Hiking", "See you Saturday!", "10:42", unreadCount = 3),
                    ChatRoomUi("books", "Books", null, "Mon", unreadCount = 0),
                    ChatRoomUi(
                        "climbing",
                        "Climbing",
                        null,
                        "Tue",
                        unreadCount = 0,
                        pending = RoomPending.JOIN
                    ),
                ),
            ),
            onAction = {},
        )
    }
}
