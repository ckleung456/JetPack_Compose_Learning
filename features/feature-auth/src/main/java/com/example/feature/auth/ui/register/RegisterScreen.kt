package com.example.feature.auth.ui.register

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.feature.auth.R
import com.example.feature.auth.model.domain.AuthValidation
import com.example.feature.auth.model.domain.BiometricPurpose
import com.example.feature.auth.model.domain.FormErrors
import com.example.feature.auth.model.domain.RegisterAction
import com.example.feature.auth.model.domain.RegisterEvent
import com.example.feature.auth.model.domain.RegisterState
import com.example.feature.auth.model.domain.tests.AuthTestTags
import com.example.feature.auth.ui.components.ConnectionBannerView
import com.example.feature.auth.ui.components.AuthFormScaffold
import com.example.feature.auth.ui.components.AuthTextField
import com.example.feature.auth.ui.components.BiometricOfferDialog
import com.example.feature.auth.ui.components.biometricPromptText
import com.example.feature.auth.ui.components.FormError
import com.example.feature.auth.ui.components.PasswordField
import com.example.feature.auth.ui.components.SubmitButton
import com.example.presentation.biometric.rememberBiometricPrompt
import com.example.presentation.model.UiText
import com.example.shared.lib.ObserveAsEvents

@Composable
fun RegisterRoot(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: RegisterViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val promptText = biometricPromptText(BiometricPurpose.ENROLL)
    val showPrompt =
        rememberBiometricPrompt { viewModel.onAction(RegisterAction.OnBiometricResult(it)) }
    ObserveAsEvents(viewModel.events) { event ->
        when (event) {
            RegisterEvent.NavigateBack -> onNavigateBack()
            is RegisterEvent.ShowBiometricPrompt -> showPrompt(event.cipher, promptText)
        }
    }
    RegisterScreen(state = state, onAction = viewModel::onAction, modifier = modifier)
}

@Composable
fun RegisterScreen(
    state: RegisterState,
    onAction: (RegisterAction) -> Unit,
    modifier: Modifier = Modifier
) {
    AuthFormScaffold(
        title = stringResource(R.string.auth_register_title),
        subtitle = stringResource(R.string.auth_register_subtitle),
        modifier = modifier.testTag(AuthTestTags.REGISTER_SCREEN),
        banner = {
            state.connectionBanner?.let { banner ->
                ConnectionBannerView(
                    banner,
                    onRetry = { onAction(RegisterAction.OnRetryConnection) })
            }
        },
    ) {
        AuthTextField(
            value = state.displayName,
            onValueChange = { onAction(RegisterAction.OnDisplayNameChange(it)) },
            label = stringResource(R.string.auth_display_name),
            error = state.errors.displayName,
            keyboardType = KeyboardType.Text,
            imeAction = ImeAction.Next,
            testTag = AuthTestTags.DISPLAY_NAME,
            enabled = !state.isSubmitting,
        )
        AuthTextField(
            value = state.email,
            onValueChange = { onAction(RegisterAction.OnEmailChange(it)) },
            label = stringResource(R.string.auth_email),
            error = state.errors.email,
            keyboardType = KeyboardType.Email,
            imeAction = ImeAction.Next,
            testTag = AuthTestTags.EMAIL,
            enabled = !state.isSubmitting,
        )
        PasswordField(
            value = state.password,
            onValueChange = { onAction(RegisterAction.OnPasswordChange(it)) },
            isVisible = state.isPasswordVisible,
            onToggleVisibility = { onAction(RegisterAction.OnTogglePasswordVisibility) },
            error = state.errors.password,
            onDone = { onAction(RegisterAction.OnSubmit) },
            supportingText = stringResource(
                R.string.auth_password_hint,
                AuthValidation.MIN_PASSWORD_LENGTH
            ),
            enabled = !state.isSubmitting,
        )
        FormError(state.errors.form)
        SubmitButton(
            text = stringResource(R.string.auth_create_account),
            enabled = state.canSubmit,
            isLoading = state.isSubmitting,
            onClick = { onAction(RegisterAction.OnSubmit) },
        )
        TextButton(
            onClick = { onAction(RegisterAction.OnLoginClick) },
            enabled = !state.isSubmitting,
            modifier = Modifier.testTag(AuthTestTags.SWITCH),
        ) {
            Text(
                stringResource(R.string.auth_have_account),
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
    if (state.isBiometricOfferShown) {
        BiometricOfferDialog(
            onEnable = { onAction(RegisterAction.OnEnableBiometricClick) },
            onDecline = { onAction(RegisterAction.OnDeclineBiometricClick) },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun RegisterScreenPreview() {
    MaterialTheme {
        RegisterScreen(
            state = RegisterState(
                displayName = "Sam",
                email = "sam@example",
                errors = FormErrors(email = UiText.StringResource(R.string.auth_error_email)),
            ),
            onAction = {},
        )
    }
}
