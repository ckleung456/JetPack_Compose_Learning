package com.example.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/** Widest a bubble may grow before its text wraps. */
private val MAX_BUBBLE_WIDTH = 320.dp

/**
 * A chat message bubble, shared by every chat-like screen (assistant, chat rooms).
 *
 * The current user's messages ([isMine]) sit at the end with the primary container color; everyone else's sit at
 * the start. The corner nearest the speaker is squared off so the bubble points at its side.
 *
 * @param header shown above the text inside the bubble, e.g. the sender's name for other people's messages.
 * @param leading shown beside the bubble on the side away from the speaker, e.g. a resend button. For the
 *   current user's messages that is before the bubble; for others', after it.
 * @param announce read the bubble out to accessibility services when it appears (for replies that arrive).
 * @param bubbleModifier applied to the bubble surface itself, e.g. a test tag.
 */
@Composable
fun ChatBubble(
    text: String,
    isMine: Boolean,
    modifier: Modifier = Modifier,
    bubbleModifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
    leading: (@Composable RowScope.() -> Unit)? = null,
    announce: Boolean = false,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isMine) leading?.invoke(this)
        Surface(
            shape = RoundedCornerShape(
                topStart = 16.dp, topEnd = 16.dp,
                bottomStart = if (isMine) 16.dp else 4.dp,
                bottomEnd = if (isMine) 4.dp else 16.dp,
            ),
            color = if (isMine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .weight(1f, fill = false) // Leaves room for the leading slot on narrow screens instead of pushing it off.
                .widthIn(max = MAX_BUBBLE_WIDTH)
                .then(bubbleModifier)
                .then(if (announce) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                header?.invoke()
                Text(text = text, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (!isMine) leading?.invoke(this)
    }
}

@Preview(showBackground = true)
@Composable
private fun ChatBubblePreview() {
    MaterialTheme {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(12.dp)) {
            ChatBubble(
                text = "Hi! Anyone here?",
                isMine = false,
                header = {
                    Text(
                        "Alex",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                },
            )
            ChatBubble(text = "Yes, I'm here.", isMine = true)
        }
    }
}
