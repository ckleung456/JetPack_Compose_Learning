package com.example.feature.chat.ui.room

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.feature.chat.R
import com.example.feature.chat.model.domain.MessageStatus
import com.example.feature.chat.model.domain.tests.ChatTestTags
import com.example.feature.chat.model.domain.ChatMessageUi
import com.example.feature.chat.model.domain.chatroom.ChatRoomAction
import com.example.feature.chat.model.domain.chatroom.ChatRoomEvent
import com.example.feature.chat.model.domain.chatroom.ChatRoomState
import com.example.feature.chat.ui.rooms.OfflineBanner
import com.example.presentation.AppTopBar
import com.example.presentation.ChatBubble
import com.example.shared.lib.ObserveAsEvents
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch

@Composable
fun ChatRoomRoot(
    onBack: () -> Unit,
    viewModel: ChatRoomViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    ObserveAsEvents(viewModel.events) { event ->
        when (event) {
            ChatRoomEvent.NavigateBack -> onBack()
            is ChatRoomEvent.ShowMessage -> scope.launch {
                snackbarHostState.showSnackbar(
                    event.message.asString(
                        context
                    )
                )
            }
        }
    }
    LifecycleResumeEffect(viewModel) {
        viewModel.onAction(ChatRoomAction.OnVisibilityChange(true))
        onPauseOrDispose { viewModel.onAction(ChatRoomAction.OnVisibilityChange(false)) }
    }

    ChatRoomScreen(
        state = state,
        onAction = viewModel::onAction,
        modifier = modifier,
        snackbarHostState = snackbarHostState
    )
}

@Composable
fun ChatRoomScreen(
    state: ChatRoomState,
    onAction: (ChatRoomAction) -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            AppTopBar(
                title = state.roomName,
                onBackClick = { onAction(ChatRoomAction.OnBackClick) })
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
        ) {
            if (!state.isOnline) OfflineBanner(insecure = state.isInsecure)
            MessageList(messages = state, onAction = onAction, modifier = Modifier.weight(1f))
            InputRow(state = state, onAction = onAction)
        }
    }
}

@Composable
private fun MessageList(
    messages: ChatRoomState,
    onAction: (ChatRoomAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val newest = messages.messages.firstOrNull()?.id
    // Reversed list: index 0 is the newest message at the bottom. Follow new messages when already at the bottom
    // or when the new message is mine.
    LaunchedEffect(newest) {
        val mine = messages.messages.firstOrNull()?.isMine == true
        if (mine || listState.firstVisibleItemIndex <= 1) listState.animateScrollToItem(0)
    }
    // The oldest message is the last message item; the loading row, if any, comes after it. Asks again when a loaded
    // page grows the list while still at the top.
    val messageCount by rememberUpdatedState(messages.messages.size)
    val atOldest by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
                ?: return@derivedStateOf false
            last >= messageCount - 1
        }
    }
    LaunchedEffect(atOldest, messages.messages.size) {
        if (atOldest && messages.messages.isNotEmpty()) onAction(ChatRoomAction.OnReachedOldest)
    }
    LazyColumn(
        state = listState,
        reverseLayout = true,
        modifier = modifier
            .fillMaxWidth()
            .testTag(ChatTestTags.MESSAGES),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom),
    ) {
        items(items = messages.messages, key = { it.id }) { message ->
            MessageItem(
                message = message,
                onResend = { onAction(ChatRoomAction.OnResend(message.id)) })
        }
        if (messages.loadingOlder) {
            item(key = ChatTestTags.LOADING_OLDER) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentWidth()
                        .padding(8.dp)
                        .size(24.dp)
                        .testTag(ChatTestTags.LOADING_OLDER),
                    strokeWidth = 2.dp,
                )
            }
        }
    }
}

@Composable
private fun MessageItem(message: ChatMessageUi, onResend: () -> Unit) {
    Column(
        horizontalAlignment = if (message.isMine) Alignment.End else Alignment.Start,
        modifier = Modifier.fillMaxWidth()
    ) {
        ChatBubble(
            text = message.text,
            isMine = message.isMine,
            bubbleModifier = Modifier.testTag(ChatTestTags.message(message.id)),
            announce = !message.isMine,
            header = if (message.showSender) {
                {
                    Column {
                        Text(
                            text = message.senderName.ifBlank { stringResource(R.string.chat_anonymous) },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (message.senderDeleted) {
                            Text(
                                text = stringResource(R.string.chat_deleted_user),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag(ChatTestTags.deletedUser(message.id)),
                            )
                        }
                    }
                }
            } else {
                null
            },
            leading = when (message.status) {
                MessageStatus.FAILED -> {
                    {
                        IconButton(
                            onClick = onResend,
                            modifier = Modifier.testTag(ChatTestTags.resend(message.id))
                        ) {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = stringResource(R.string.chat_resend),
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }

                MessageStatus.SENDING -> {
                    {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(8.dp)
                                .size(14.dp),
                            strokeWidth = 2.dp
                        )
                    }
                }

                MessageStatus.SENT -> null
            },
        )
        Text(
            text = if (message.status == MessageStatus.FAILED) stringResource(R.string.chat_not_sent) else message.timeLabel,
            style = MaterialTheme.typography.labelSmall,
            color = if (message.status == MessageStatus.FAILED) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun InputRow(state: ChatRoomState, onAction: (ChatRoomAction) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = state.input,
            onValueChange = { onAction(ChatRoomAction.OnInputChange(it)) },
            placeholder = { Text(stringResource(R.string.chat_input_hint)) },
            maxLines = 4,
            shape = RoundedCornerShape(24.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onAction(ChatRoomAction.OnSend) }),
            modifier = Modifier
                .weight(1f)
                .testTag(ChatTestTags.INPUT),
        )
        IconButton(
            onClick = { onAction(ChatRoomAction.OnSend) },
            enabled = state.canSend,
            modifier = Modifier.testTag(ChatTestTags.SEND),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.Send,
                contentDescription = stringResource(R.string.chat_send)
            )
        }
    }
}

@Preview
@Composable
private fun ChatRoomScreenPreview() {
    MaterialTheme {
        ChatRoomScreen(
            state = ChatRoomState(
                roomName = "Hiking",
                isOnline = true,
                messages = persistentListOf(
                    ChatMessageUi(
                        "3",
                        "Did that send?",
                        "Me",
                        true,
                        MessageStatus.FAILED,
                        "10:44",
                        false
                    ),
                    ChatMessageUi(
                        "2",
                        "Count me in",
                        "Me",
                        true,
                        MessageStatus.SENT,
                        "10:43",
                        false
                    ),
                    ChatMessageUi(
                        "1",
                        "Trail at 9 on Saturday?",
                        "Alex",
                        false,
                        MessageStatus.SENT,
                        "10:42",
                        true
                    ),
                ),
            ),
            onAction = {},
        )
    }
}
