package com.example.feature.assistant.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.feature.assistant.R
import com.example.feature.assistant.domain.AssistantSuggestion
import com.example.feature.assistant.model.AssistantAction
import com.example.feature.assistant.model.AssistantState
import com.example.feature.assistant.model.ChatMessageUi
import com.example.presentation.model.asString
import kotlinx.collections.immutable.ImmutableList

/** The chat box: header, conversation, suggestion chips and the input row. Stateless. */
@Composable
fun AssistantChatPanel(
    state: AssistantState,
    onAction: (AssistantAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .widthIn(max = 480.dp)
            .fillMaxWidth()
            .testTag(AssistantTestTags.PANEL),
        shape = RoundedCornerShape(20.dp),
        tonalElevation = 6.dp,
        shadowElevation = 12.dp,
    ) {
        Column {
            PanelHeader(onClose = { onAction(AssistantAction.OnDismiss) })
            HorizontalDivider()
            MessageList(
                messages = state.messages,
                isThinking = state.isThinking,
                // Takes the free space so the input row stays at the bottom of the box.
                modifier = Modifier.weight(1f),
            )
            SuggestionRow(suggestions = state.suggestions, onAction = onAction)
            InputRow(state = state, onAction = onAction)
        }
    }
}

@Composable
private fun PanelHeader(onClose: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.assistant_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onClose, modifier = Modifier.testTag(AssistantTestTags.CLOSE)) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.assistant_close))
        }
    }
}

@Composable
private fun MessageList(
    messages: ImmutableList<ChatMessageUi>,
    isThinking: Boolean,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size, isThinking) {
        val last = messages.size + (if (isThinking) 1 else 0) - 1
        if (last >= 0) listState.animateScrollToItem(last)
    }
    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxWidth()
            .testTag(AssistantTestTags.MESSAGES),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(items = messages, key = { it.id }) { message -> MessageBubble(message) }
        if (isThinking) {
            item(key = "thinking") {
                Text(
                    text = stringResource(R.string.assistant_thinking),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag(AssistantTestTags.THINKING),
                )
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessageUi) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (message.fromUser) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 16.dp, topEnd = 16.dp,
                bottomStart = if (message.fromUser) 16.dp else 4.dp,
                bottomEnd = if (message.fromUser) 4.dp else 16.dp,
            ),
            color = if (message.fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .testTag(AssistantTestTags.message(message.id))
                .then(if (message.fromUser) Modifier else Modifier.semantics { liveRegion = LiveRegionMode.Polite }),
        ) {
            Text(
                text = message.message.asString(),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun SuggestionRow(
    suggestions: ImmutableList<AssistantSuggestion>,
    onAction: (AssistantAction) -> Unit,
) {
    if (suggestions.isEmpty()) return
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(suggestions) { index, suggestion ->
            val label = suggestion.label.asString()
            SuggestionChip(
                onClick = { onAction(AssistantAction.OnSuggestionClick(suggestion, label)) },
                label = { Text(label) },
                modifier = Modifier.testTag(AssistantTestTags.suggestion(index)),
            )
        }
    }
}

@Composable
private fun InputRow(state: AssistantState, onAction: (AssistantAction) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = state.input,
            onValueChange = { onAction(AssistantAction.OnInputChange(it)) },
            placeholder = { Text(stringResource(R.string.assistant_input_hint)) },
            singleLine = true,
            shape = RoundedCornerShape(24.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onAction(AssistantAction.OnSend) }),
            modifier = Modifier
                .weight(1f)
                .testTag(AssistantTestTags.INPUT),
        )
        IconButton(
            onClick = { onAction(AssistantAction.OnSend) },
            enabled = state.canSend,
            modifier = Modifier.testTag(AssistantTestTags.SEND),
        ) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.assistant_send))
        }
    }
}
