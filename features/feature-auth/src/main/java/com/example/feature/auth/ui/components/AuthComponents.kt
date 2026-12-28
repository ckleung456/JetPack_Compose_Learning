package com.example.feature.auth.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.feature.auth.R
import com.example.feature.auth.model.domain.tests.AuthTestTags
import com.example.feature.auth.model.domain.BiometricPurpose
import com.example.presentation.biometric.BiometricPromptText
import com.example.presentation.model.UiText

/** Centered, scrollable form that stays above the keyboard. */
@Composable
fun AuthFormScaffold(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    banner: @Composable () -> Unit = {}, // Sticky above the form: it stays while the form scrolls.
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(modifier = modifier, topBar = banner) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        ) {
            Column(
                modifier = Modifier.widthIn(max = 480.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(text = title, style = MaterialTheme.typography.headlineMedium)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                content()
            }
        }
    }
}

@Composable
fun AuthTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    error: UiText?,
    keyboardType: KeyboardType,
    imeAction: ImeAction,
    testTag: String,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    enabled: Boolean = true,
    onImeAction: () -> Unit = {},
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        isError = error != null,
        supportingText = (error?.asString() ?: supportingText)?.let { text -> { Text(text) } },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
        keyboardActions = KeyboardActions(onAny = { onImeAction() }),
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag),
    )
}

@Composable
fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    isVisible: Boolean,
    onToggleVisibility: () -> Unit,
    error: UiText?,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    enabled: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(R.string.auth_password)) },
        singleLine = true,
        enabled = enabled,
        isError = error != null,
        supportingText = (error?.asString() ?: supportingText)?.let { text -> { Text(text) } },
        visualTransformation = if (isVisible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done
        ),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        trailingIcon = {
            IconButton(
                onClick = onToggleVisibility,
                modifier = Modifier.testTag(AuthTestTags.PASSWORD_TOGGLE)
            ) {
                Icon(
                    imageVector = if (isVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = stringResource(if (isVisible) R.string.auth_hide_password else R.string.auth_show_password),
                )
            }
        },
        modifier = modifier
            .fillMaxWidth()
            .testTag(AuthTestTags.PASSWORD),
    )
}

/** A form-level error (wrong credentials, network), announced by screen readers when it appears. */
@Composable
fun FormError(error: UiText?, modifier: Modifier = Modifier) {
    if (error == null) return
    Text(
        text = error.asString(),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier
            .testTag(AuthTestTags.FORM_ERROR)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
fun SubmitButton(
    text: String,
    enabled: Boolean,
    isLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .testTag(AuthTestTags.SUBMIT),
    ) {
        if (isLoading) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            Text(text)
        }
    }
}

@Composable
fun BiometricOfferDialog(onEnable: () -> Unit, onDecline: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDecline,
        title = { Text(stringResource(R.string.auth_biometric_offer_title)) },
        text = { Text(stringResource(R.string.auth_biometric_offer_message)) },
        confirmButton = {
            TextButton(
                onClick = onEnable,
                modifier = Modifier.testTag(AuthTestTags.BIOMETRIC_ENABLE)
            ) {
                Text(stringResource(R.string.auth_biometric_offer_enable))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDecline,
                modifier = Modifier.testTag(AuthTestTags.BIOMETRIC_DECLINE)
            ) {
                Text(stringResource(R.string.auth_biometric_offer_not_now))
            }
        },
        modifier = Modifier.testTag(AuthTestTags.BIOMETRIC_OFFER),
    )
}

/** The prompt's text for [purpose]. */
@Composable
fun biometricPromptText(purpose: BiometricPurpose) = BiometricPromptText(
    title = stringResource(
        if (purpose == BiometricPurpose.ENROLL) R.string.auth_biometric_prompt_enroll_title else R.string.auth_biometric_prompt_sign_in_title
    ),
    subtitle = stringResource(R.string.auth_biometric_prompt_subtitle),
    cancel = stringResource(R.string.auth_biometric_prompt_cancel),
)
