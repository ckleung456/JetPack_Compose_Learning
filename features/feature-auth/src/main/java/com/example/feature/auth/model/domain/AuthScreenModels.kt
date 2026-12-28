package com.example.feature.auth.model.domain

import androidx.compose.runtime.Immutable
import com.example.presentation.biometric.BiometricPromptResult
import javax.crypto.Cipher

enum class BiometricPurpose { ENROLL, SIGN_IN }

enum class ConnectionBanner { SHOWN, RETRYING }

@Immutable
data class LoginState(
    val email: String = "",
    val password: String = "",
    val isPasswordVisible: Boolean = false,
    val isSubmitting: Boolean = false,
    val canSubmit: Boolean = false,
    val errors: FormErrors = FormErrors(),
    val biometricEmail: String? = null,
    val isBiometricOfferShown: Boolean = false,
    val connectionBanner: ConnectionBanner? = null,
)

sealed interface LoginAction {
    data class OnEmailChange(val email: String) : LoginAction
    data class OnPasswordChange(val password: String) : LoginAction
    data object OnTogglePasswordVisibility : LoginAction
    data object OnSubmit : LoginAction
    data object OnRegisterClick : LoginAction
    data object OnBiometricSignInClick : LoginAction
    data object OnEnableBiometricClick : LoginAction
    data object OnDeclineBiometricClick : LoginAction
    data class OnBiometricResult(val result: BiometricPromptResult) : LoginAction
    data object OnRetryConnection : LoginAction
}

sealed interface LoginEvent {
    data object NavigateToRegister : LoginEvent
    data class ShowBiometricPrompt(val cipher: Cipher, val purpose: BiometricPurpose) : LoginEvent
}

@Immutable
data class RegisterState(
    val displayName: String = "",
    val email: String = "",
    val password: String = "",
    val isPasswordVisible: Boolean = false,
    val isSubmitting: Boolean = false,
    val canSubmit: Boolean = false,
    val errors: FormErrors = FormErrors(),
    val isBiometricOfferShown: Boolean = false,
    val connectionBanner: ConnectionBanner? = null,
)

sealed interface RegisterAction {
    data class OnDisplayNameChange(val displayName: String) : RegisterAction
    data class OnEmailChange(val email: String) : RegisterAction
    data class OnPasswordChange(val password: String) : RegisterAction
    data object OnTogglePasswordVisibility : RegisterAction
    data object OnSubmit : RegisterAction
    data object OnLoginClick : RegisterAction
    data object OnEnableBiometricClick : RegisterAction
    data object OnDeclineBiometricClick : RegisterAction
    data class OnBiometricResult(val result: BiometricPromptResult) : RegisterAction
    data object OnRetryConnection : RegisterAction
}

sealed interface RegisterEvent {
    data object NavigateBack : RegisterEvent
    data class ShowBiometricPrompt(val cipher: Cipher) : RegisterEvent
}
