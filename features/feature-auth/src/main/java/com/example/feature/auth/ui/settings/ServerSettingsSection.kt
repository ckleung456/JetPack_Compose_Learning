package com.example.feature.auth.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.auth.mode.AppMode
import com.example.feature.auth.R
import com.example.feature.auth.model.domain.BiometricPurpose
import com.example.feature.auth.model.domain.BiometricSetting
import com.example.feature.auth.model.domain.ServerSettings
import com.example.feature.auth.model.domain.ServerSettingsAction
import com.example.feature.auth.model.domain.ServerSettingsDialog
import com.example.feature.auth.model.domain.ServerSettingsEvent
import com.example.feature.auth.model.domain.ServerSettingsState
import com.example.feature.auth.model.domain.tests.ServerSettingsTestTags
import com.example.feature.auth.ui.components.FormError
import com.example.feature.auth.ui.components.biometricPromptText
import com.example.presentation.biometric.rememberBiometricPrompt
import com.example.presentation.model.UiText
import com.example.presentation.settings.SettingsSection
import com.example.shared.lib.ObserveAsEvents
import javax.inject.Inject

class ServerSettingsSection @Inject constructor() : SettingsSection {
    override val key = "server"
    override val order = 0
    override val title = R.string.settings_section_server

    @Composable
    override fun Content(modifier: Modifier) {
        val viewModel: ServerSettingsViewModel = hiltViewModel()
        val state by viewModel.state.collectAsStateWithLifecycle()
        val promptText = biometricPromptText(BiometricPurpose.ENROLL)
        val showPrompt =
            rememberBiometricPrompt { viewModel.onAction(ServerSettingsAction.OnBiometricResult(it)) }
        ObserveAsEvents(viewModel.events) { event ->
            when (event) {
                is ServerSettingsEvent.ShowBiometricPrompt -> showPrompt(event.cipher, promptText)
            }
        }
        ServerSettingsContent(state = state, onAction = viewModel::onAction, modifier = modifier)
    }
}

@Composable
fun ServerSettingsContent(
    state: ServerSettingsState,
    onAction: (ServerSettingsAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val settings = state.settings ?: return
    Column(modifier = modifier) {
        if (state.isBusy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        // Debug only: staging and release always use the server, so there's nothing to choose.
        if (settings.showServerOption) {
            SwitchRow(
                title = stringResource(R.string.settings_use_server),
                subtitle = stringResource(
                    if (settings.mode == AppMode.SERVER) R.string.settings_use_server_on else R.string.settings_use_server_off,
                    settings.serverUrl,
                ),
                checked = settings.mode == AppMode.SERVER,
                enabled = !state.isBusy,
                onCheckedChange = { onAction(ServerSettingsAction.OnUseServerChange(it)) },
                testTag = ServerSettingsTestTags.USE_SERVER,
            )
        }
        val showBiometric = settings.biometric != BiometricSetting.UNAVAILABLE
        if (showBiometric) {
            if (settings.showServerOption) HorizontalDivider()
            SwitchRow(
                title = stringResource(R.string.settings_biometric),
                subtitle = stringResource(
                    when (settings.biometric) {
                        BiometricSetting.ON -> R.string.settings_biometric_on
                        BiometricSetting.PENDING -> R.string.settings_biometric_pending
                        else -> R.string.settings_biometric_off
                    }
                ),
                checked = settings.biometric != BiometricSetting.OFF,
                enabled = !state.isBusy,
                onCheckedChange = { onAction(ServerSettingsAction.OnBiometricChange(it)) },
                testTag = ServerSettingsTestTags.BIOMETRIC,
            )
        }
        if (settings.email != null) {
            if (settings.showServerOption || showBiometric) HorizontalDivider()
            Text(
                text = stringResource(R.string.settings_signed_in_as, settings.email),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
            )
            Row(
                modifier = Modifier.padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TextButton(
                    onClick = { onAction(ServerSettingsAction.OnSignOutClick(everywhere = false)) },
                    enabled = !state.isBusy,
                    modifier = Modifier.testTag(ServerSettingsTestTags.SIGN_OUT),
                ) { Text(stringResource(R.string.settings_sign_out)) }
                TextButton(
                    onClick = { onAction(ServerSettingsAction.OnSignOutClick(everywhere = true)) },
                    enabled = !state.isBusy,
                    modifier = Modifier.testTag(ServerSettingsTestTags.SIGN_OUT_EVERYWHERE),
                ) { Text(stringResource(R.string.settings_sign_out_everywhere)) }
            }
            Row(
                modifier = Modifier.padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TextButton(
                    onClick = { onAction(ServerSettingsAction.OnChangePasswordClick) },
                    enabled = !state.isBusy,
                    modifier = Modifier.testTag(ServerSettingsTestTags.CHANGE_PASSWORD),
                ) { Text(stringResource(R.string.settings_change_password)) }
                TextButton(
                    onClick = { onAction(ServerSettingsAction.OnDeleteAccountClick) },
                    enabled = !state.isBusy,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag(ServerSettingsTestTags.DELETE_ACCOUNT),
                ) { Text(stringResource(R.string.settings_delete_account)) }
            }
        }
        state.notice?.let {
            Text(
                text = it.asString(),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag(ServerSettingsTestTags.NOTICE),
            )
        }
        state.message?.let {
            Text(
                text = it.asString(),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
    when (val dialog = state.dialog) {
        is ServerSettingsDialog.ChangePassword -> ChangePasswordDialog(dialog, onAction)
        is ServerSettingsDialog.DeleteAccount -> DeleteAccountDialog(dialog, onAction)
        is ServerSettingsDialog.ConfirmUseLocal, is ServerSettingsDialog.ConfirmSignOut -> ConfirmDialog(
            dialog,
            onAction
        )

        null -> Unit
    }
}

@Composable
private fun ConfirmDialog(dialog: ServerSettingsDialog, onAction: (ServerSettingsAction) -> Unit) {
    run {
        AlertDialog(
            onDismissRequest = { onAction(ServerSettingsAction.OnDialogDismiss) },
            title = {
                Text(
                    stringResource(
                        when (dialog) {
                            is ServerSettingsDialog.ConfirmSignOut ->
                                if (dialog.everywhere) {
                                    R.string.settings_sign_out_everywhere
                                } else {
                                    R.string.settings_sign_out
                                }

                            else -> R.string.settings_confirm_local_title
                        }
                    )
                )
            },
            text = {
                Text(
                    stringResource(
                        when (dialog) {
                            is ServerSettingsDialog.ConfirmSignOut ->
                                if (dialog.everywhere) R.string.settings_confirm_sign_out_everywhere else R.string.settings_confirm_sign_out

                            else -> R.string.settings_confirm_local_message
                        }
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { onAction(ServerSettingsAction.OnDialogConfirm) },
                    modifier = Modifier.testTag(ServerSettingsTestTags.CONFIRM),
                ) { Text(stringResource(R.string.settings_continue)) }
            },
            dismissButton = {
                TextButton(onClick = { onAction(ServerSettingsAction.OnDialogDismiss) }) {
                    Text(stringResource(R.string.settings_cancel))
                }
            },
        )
    }
}

@Composable
private fun ChangePasswordDialog(
    dialog: ServerSettingsDialog.ChangePassword,
    onAction: (ServerSettingsAction) -> Unit
) {
    AlertDialog(
        onDismissRequest = { onAction(ServerSettingsAction.OnDialogDismiss) },
        title = { Text(stringResource(R.string.settings_change_password)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.settings_change_password_message),
                    style = MaterialTheme.typography.bodyMedium
                )
                DialogPasswordField(
                    label = stringResource(R.string.settings_current_password),
                    value = dialog.currentPassword,
                    onValueChange = { onAction(ServerSettingsAction.OnCurrentPasswordChange(it)) },
                    error = dialog.currentError,
                    enabled = !dialog.isSubmitting,
                    testTag = ServerSettingsTestTags.CURRENT_PASSWORD,
                )
                DialogPasswordField(
                    label = stringResource(R.string.settings_new_password),
                    value = dialog.newPassword,
                    onValueChange = { onAction(ServerSettingsAction.OnNewPasswordChange(it)) },
                    error = dialog.newError,
                    enabled = !dialog.isSubmitting,
                    testTag = ServerSettingsTestTags.NEW_PASSWORD,
                )
                dialog.formError?.let { FormError(it) }
                if (dialog.isSubmitting) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onAction(ServerSettingsAction.OnDialogConfirm) },
                enabled = dialog.canSubmit,
                modifier = Modifier.testTag(ServerSettingsTestTags.CONFIRM),
            ) { Text(stringResource(R.string.settings_change_password_confirm)) }
        },
        dismissButton = {
            TextButton(
                onClick = { onAction(ServerSettingsAction.OnDialogDismiss) },
                enabled = !dialog.isSubmitting
            ) { Text(stringResource(R.string.settings_cancel)) }
        },
    )
}

@Composable
private fun DeleteAccountDialog(
    dialog: ServerSettingsDialog.DeleteAccount,
    onAction: (ServerSettingsAction) -> Unit
) {
    AlertDialog(
        onDismissRequest = { onAction(ServerSettingsAction.OnDialogDismiss) },
        title = { Text(stringResource(R.string.settings_delete_account_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.settings_delete_account_message),
                    style = MaterialTheme.typography.bodyMedium
                )
                DialogPasswordField(
                    label = stringResource(R.string.settings_current_password),
                    value = dialog.password,
                    onValueChange = { onAction(ServerSettingsAction.OnDeletePasswordChange(it)) },
                    error = dialog.passwordError,
                    enabled = !dialog.isSubmitting,
                    testTag = ServerSettingsTestTags.DELETE_PASSWORD,
                )
                dialog.formError?.let { FormError(it) }
                if (dialog.isSubmitting) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onAction(ServerSettingsAction.OnDialogConfirm) },
                enabled = dialog.canSubmit,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.testTag(ServerSettingsTestTags.CONFIRM),
            ) { Text(stringResource(R.string.settings_delete_account_confirm)) }
        },
        dismissButton = {
            TextButton(
                onClick = { onAction(ServerSettingsAction.OnDialogDismiss) },
                enabled = !dialog.isSubmitting
            ) { Text(stringResource(R.string.settings_cancel)) }
        },
    )
}

@Composable
private fun DialogPasswordField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    error: UiText?,
    enabled: Boolean,
    testTag: String,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        isError = error != null,
        supportingText = error?.let { { Text(it.asString()) } },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
    )
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ServerSettingsPreview() {
    MaterialTheme {
        ServerSettingsContent(
            state = ServerSettingsState(
                settings = ServerSettings(
                    AppMode.SERVER,
                    "http://10.0.2.2:8080/",
                    "sam@example.com",
                    BiometricSetting.ON
                ),
            ),
            onAction = {},
        )
    }
}
