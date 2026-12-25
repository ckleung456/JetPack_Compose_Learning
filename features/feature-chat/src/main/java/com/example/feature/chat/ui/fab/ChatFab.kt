package com.example.feature.chat.ui.fab

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.feature.chat.R
import com.example.feature.chat.model.domain.tests.ChatTestTags

/** The app-wide chat button, with a badge counting unread messages across all rooms. */
@Composable
fun ChatFab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ChatFabViewModel = hiltViewModel(),
) {
    val unreadCount by viewModel.unreadCount.collectAsStateWithLifecycle()
    ChatFabContent(unreadCount = unreadCount, onClick = onClick, modifier = modifier)
}

@Composable
fun ChatFabContent(
    unreadCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = if (unreadCount > 0) {
        pluralStringResource(R.plurals.chat_open_with_unread, unreadCount, unreadCount)
    } else {
        stringResource(R.string.chat_open)
    }
    BadgedBox(
        modifier = modifier,
        badge = {
            if (unreadCount > 0) {
                Badge(modifier = Modifier.testTag(ChatTestTags.FAB_BADGE)) {
                    Text(if (unreadCount > MAX_BADGE) "$MAX_BADGE+" else unreadCount.toString())
                }
            }
        },
    ) {
        FloatingActionButton(
            onClick = onClick,
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier
                .testTag(ChatTestTags.FAB)
                .semantics { contentDescription = description },
        ) {
            Icon(Icons.Outlined.Forum, contentDescription = null)
        }
    }
}

private const val MAX_BADGE = 99

@Preview
@Composable
private fun ChatFabPreview() {
    MaterialTheme { ChatFabContent(unreadCount = 3, onClick = {}) }
}
