package com.example.feature.auth.model.domain

import androidx.compose.runtime.Immutable
import com.example.auth.mode.AppMode
import com.example.presentation.biometric.BiometricPromptResult
import com.example.presentation.model.UiText
import javax.crypto.Cipher

enum class BiometricSetting {
    /** Not offered: no server, nobody signed in, or no usable biometric on this device. */
    UNAVAILABLE,
    OFF,

    /** Off now; offered at the next password sign in. */
    PENDING,
    ON,
}

data class ServerSettings(
    val mode: AppMode,
    val serverUrl: String,
    val email: String?,
    val biometric: BiometricSetting,
    val showServerOption: Boolean = true, // Debug only: staging and release always use the server, so Settings doesn't offer the switch
)

@Immutable
sealed interface ServerSettingsDialog {
    data object ConfirmUseLocal : ServerSettingsDialog

    data class ConfirmSignOut(val everywhere: Boolean) : ServerSettingsDialog

    /** The passwords are held here, in memory only (never in saved state). */
    data class ChangePassword(
        val currentPassword: String = "",
        val newPassword: String = "",
        val isSubmitting: Boolean = false,
        val currentError: UiText? = null,
        val newError: UiText? = null,
        val formError: UiText? = null,
    ) : ServerSettingsDialog {
        val canSubmit get() = !isSubmitting && currentPassword.isNotEmpty() && newPassword.isNotEmpty()
    }

    data class DeleteAccount(
        val password: String = "",
        val isSubmitting: Boolean = false,
        val passwordError: UiText? = null,
        val formError: UiText? = null,
    ) : ServerSettingsDialog {
        val canSubmit get() = !isSubmitting && password.isNotEmpty()
    }
}

sealed interface ServerSettingsEvent {
    /** Ask for the fingerprint, to save the new password for fingerprint sign-in. */
    data class ShowBiometricPrompt(val cipher: Cipher) : ServerSettingsEvent
}

@Immutable
data class ServerSettingsState(
    val settings: ServerSettings? = null,
    val isBusy: Boolean = false,
    val dialog: ServerSettingsDialog? = null,
    /** Something didn't work. */
    val message: UiText? = null,
    /** Something worked, worth saying (the password was changed). */
    val notice: UiText? = null,
)

sealed interface ServerSettingsAction {
    data class OnUseServerChange(val useServer: Boolean) : ServerSettingsAction
    data class OnBiometricChange(val enabled: Boolean) : ServerSettingsAction
    data class OnSignOutClick(val everywhere: Boolean) : ServerSettingsAction
    data object OnDialogConfirm : ServerSettingsAction
    data object OnDialogDismiss : ServerSettingsAction
    data object OnChangePasswordClick : ServerSettingsAction
    data class OnCurrentPasswordChange(val value: String) : ServerSettingsAction
    data class OnNewPasswordChange(val value: String) : ServerSettingsAction
    data object OnDeleteAccountClick : ServerSettingsAction
    data class OnDeletePasswordChange(val value: String) : ServerSettingsAction
    data class OnBiometricResult(val result: BiometricPromptResult) : ServerSettingsAction
}
