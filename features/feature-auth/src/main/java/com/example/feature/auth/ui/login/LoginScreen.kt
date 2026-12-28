package com.example.feature.auth.ui.login

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.feature.auth.R
import com.example.feature.auth.model.domain.BiometricPurpose
import com.example.feature.auth.model.domain.FormErrors
import com.example.feature.auth.model.domain.LoginAction
import com.example.feature.auth.model.domain.LoginEvent
import com.example.feature.auth.model.domain.LoginState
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
fun LoginRoot(
    onNavigateToRegister: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LoginViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val enrollText = biometricPromptText(BiometricPurpose.ENROLL)
    val signInText = biometricPromptText(BiometricPurpose.SIGN_IN)
    val showPrompt =
        rememberBiometricPrompt { viewModel.onAction(LoginAction.OnBiometricResult(it)) }
    ObserveAsEvents(viewModel.events) { event ->
        when (event) {
            LoginEvent.NavigateToRegister -> onNavigateToRegister()
            is LoginEvent.ShowBiometricPrompt ->
                showPrompt(
                    event.cipher,
                    if (event.purpose == BiometricPurpose.ENROLL) enrollText else signInText
                )
        }
    }
    LoginScreen(state = state, onAction = viewModel::onAction, modifier = modifier)
}

@Composable
fun LoginScreen(state: LoginState, onAction: (LoginAction) -> Unit, modifier: Modifier = Modifier) {
    AuthFormScaffold(
        title = stringResource(R.string.auth_login_title),
        subtitle = stringResource(R.string.auth_login_subtitle),
        modifier = modifier.testTag(AuthTestTags.LOGIN_SCREEN),
        banner = {
            state.connectionBanner?.let { banner ->
                ConnectionBannerView(banner, onRetry = { onAction(LoginAction.OnRetryConnection) })
            }
        },
    ) {
        AuthTextField(
            value = state.email,
            onValueChange = { onAction(LoginAction.OnEmailChange(it)) },
            label = stringResource(R.string.auth_email),
            error = state.errors.email,
            keyboardType = KeyboardType.Email,
            imeAction = ImeAction.Next,
            testTag = AuthTestTags.EMAIL,
            enabled = !state.isSubmitting,
        )
        PasswordField(
            value = state.password,
            onValueChange = { onAction(LoginAction.OnPasswordChange(it)) },
            isVisible = state.isPasswordVisible,
            onToggleVisibility = { onAction(LoginAction.OnTogglePasswordVisibility) },
            error = state.errors.password,
            onDone = { onAction(LoginAction.OnSubmit) },
            enabled = !state.isSubmitting,
        )
        FormError(state.errors.form)
        SubmitButton(
            text = stringResource(R.string.auth_sign_in),
            enabled = state.canSubmit,
            isLoading = state.isSubmitting,
            onClick = { onAction(LoginAction.OnSubmit) },
        )
        if (state.biometricEmail != null) {
            OutlinedButton(
                onClick = { onAction(LoginAction.OnBiometricSignInClick) },
                enabled = !state.isSubmitting,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(AuthTestTags.BIOMETRIC_SIGN_IN),
            ) {
                Icon(Icons.Filled.Fingerprint, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.auth_biometric_sign_in))
            }
            Text(
                text = stringResource(R.string.auth_biometric_sign_in_as, state.biometricEmail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(
            onClick = { onAction(LoginAction.OnRegisterClick) },
            enabled = !state.isSubmitting,
            modifier = Modifier.testTag(AuthTestTags.SWITCH),
        ) {
            Text(
                stringResource(R.string.auth_no_account),
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
    if (state.isBiometricOfferShown) {
        BiometricOfferDialog(
            onEnable = { onAction(LoginAction.OnEnableBiometricClick) },
            onDecline = { onAction(LoginAction.OnDeclineBiometricClick) },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun LoginScreenPreview() {
    MaterialTheme {
        LoginScreen(
            state = LoginState(
                email = "sam@example.com",
                password = "secret",
                errors = FormErrors(form = UiText.StringResource(R.string.auth_error_invalid_credentials)),
            ),
            onAction = {},
        )
    }
}
