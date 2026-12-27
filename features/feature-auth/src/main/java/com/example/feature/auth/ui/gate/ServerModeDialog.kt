package com.example.feature.auth.ui.gate

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.feature.auth.R
import com.example.feature.auth.model.domain.tests.ServerModeTestTags

/**
 * The first-launch question, "Have you started the local server?". Stateless: [isChecking] and [isUnreachable] come
 * from the gate's state. It can't be dismissed; the app needs an answer.
 */
@Composable
fun ServerModeDialog(
    serverUrl: String,
    isChecking: Boolean,
    isUnreachable: Boolean,
    onYes: () -> Unit,
    onNo: () -> Unit,
    modifier: Modifier = Modifier,
    isInsecure: Boolean = false, // With isUnreachable: it answered but couldn't be verified (pinning or certificate check failed).
) {
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = {
            Text(
                stringResource(
                    when {
                        isUnreachable && isInsecure -> R.string.server_mode_insecure_title
                        isUnreachable -> R.string.server_mode_unreachable_title
                        else -> R.string.server_mode_title
                    }
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(
                        when {
                            isUnreachable && isInsecure -> R.string.server_mode_insecure_message
                            isUnreachable -> R.string.server_mode_unreachable_message
                            else -> R.string.server_mode_message
                        },
                        serverUrl,
                    )
                )
                Text(
                    stringResource(R.string.server_mode_change_later),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (isChecking) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Text(stringResource(R.string.server_mode_checking))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onYes,
                enabled = !isChecking,
                modifier = Modifier.testTag(if (isUnreachable) ServerModeTestTags.RETRY else ServerModeTestTags.YES),
            ) {
                Text(stringResource(if (isUnreachable) R.string.server_mode_retry else R.string.server_mode_yes))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onNo,
                enabled = !isChecking,
                modifier = Modifier.testTag(if (isUnreachable) ServerModeTestTags.CONTINUE_WITHOUT else ServerModeTestTags.NO),
            ) {
                Text(stringResource(if (isUnreachable) R.string.server_mode_continue_without else R.string.server_mode_no))
            }
        },
        modifier = modifier.testTag(ServerModeTestTags.DIALOG),
    )
}

@Preview
@Composable
private fun ServerModeDialogPreview() {
    MaterialTheme {
        ServerModeDialog(
            "http://10.0.2.2:8080/",
            isChecking = false,
            isUnreachable = true,
            onYes = {},
            onNo = {})
    }
}
