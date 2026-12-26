package com.example.feature.chat.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import com.example.feature.chat.R
import com.example.feature.chat.model.domain.chats.ChatRoomsDialog
import com.example.feature.chat.model.domain.tests.ChatTestTags

/** The rooms screen's dialogs. Stateless: everything comes from [dialog]. */
@Composable
fun ChatRoomsDialogHost(
    dialog: ChatRoomsDialog,
    onInputChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (dialog) {
        is ChatRoomsDialog.EditName -> InputDialog(
            title = stringResource(R.string.chat_name_title),
            message = stringResource(R.string.chat_name_message),
            label = stringResource(R.string.chat_name_label),
            input = dialog.input,
            confirmLabel = stringResource(R.string.chat_save),
            dismissLabel = stringResource(if (dialog.isRequired) R.string.chat_leave else R.string.chat_cancel),
            canConfirm = dialog.input.isNotBlank() && !dialog.isSubmitting,
            isBusy = dialog.isSubmitting,
            onInputChange = onInputChange,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )

        is ChatRoomsDialog.CreateRoom -> InputDialog(
            title = stringResource(R.string.chat_create_title),
            message = stringResource(R.string.chat_create_message),
            label = stringResource(R.string.chat_room_name_label),
            input = dialog.input,
            error = dialog.error?.asString(),
            confirmLabel = stringResource(R.string.chat_create),
            dismissLabel = stringResource(R.string.chat_cancel),
            canConfirm = dialog.input.isNotBlank() && !dialog.isSubmitting,
            isBusy = dialog.isSubmitting,
            onInputChange = onInputChange,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )

        is ChatRoomsDialog.RoomExists -> ConfirmDialog(
            title = stringResource(R.string.chat_room_exists_title),
            message = stringResource(R.string.chat_room_exists_message, dialog.room.roomName),
            confirmLabel = stringResource(R.string.chat_join),
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )

        is ChatRoomsDialog.ConfirmSignOut -> ConfirmDialog(
            title = stringResource(if (dialog.everywhere) R.string.chat_sign_out_everywhere_title else R.string.chat_sign_out_title),
            message = stringResource(
                if (dialog.everywhere) R.string.chat_sign_out_everywhere_message else R.string.chat_sign_out_message
            ),
            confirmLabel = stringResource(if (dialog.everywhere) R.string.chat_sign_out_everywhere else R.string.chat_sign_out),
            isDestructive = true,
            isBusy = dialog.isSubmitting,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )

        is ChatRoomsDialog.ConfirmDelete -> ConfirmDialog(
            title = stringResource(R.string.chat_delete_title, dialog.roomName),
            message = stringResource(R.string.chat_delete_message),
            confirmLabel = stringResource(R.string.chat_delete),
            isDestructive = true,
            isBusy = dialog.isSubmitting,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun InputDialog(
    title: String,
    message: String,
    label: String,
    input: String,
    confirmLabel: String,
    dismissLabel: String,
    canConfirm: Boolean,
    onInputChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    error: String? = null,
    isBusy: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(message, style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = input,
                    onValueChange = onInputChange,
                    label = { Text(label) },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    enabled = !isBusy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (canConfirm) onConfirm() }),
                    modifier = Modifier.testTag(ChatTestTags.DIALOG_INPUT),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm, enabled = canConfirm, modifier = Modifier.testTag(
                    ChatTestTags.DIALOG_CONFIRM
                )
            ) {
                if (isBusy) CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp
                )
                else Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag(ChatTestTags.DIALOG_DISMISS)
            ) { Text(dismissLabel) }
        },
    )
}

@Composable
private fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isDestructive: Boolean = false,
    isBusy: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(
                onClick = onConfirm, enabled = !isBusy, modifier = Modifier.testTag(
                    ChatTestTags.DIALOG_CONFIRM
                )
            ) {
                if (isBusy) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text(
                        confirmLabel,
                        color = if (isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss, enabled = !isBusy, modifier = Modifier.testTag(
                    ChatTestTags.DIALOG_DISMISS
                )
            ) {
                Text(stringResource(R.string.chat_cancel))
            }
        },
    )
}
