package com.example.feature.auth.model.domain

import androidx.compose.runtime.Immutable
import com.example.auth.mode.AppMode
import com.example.presentation.model.UiText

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
)

@Immutable
sealed interface ServerSettingsDialog {
    data object ConfirmUseLocal : ServerSettingsDialog

    data class ConfirmSignOut(val everywhere: Boolean) : ServerSettingsDialog
}

@Immutable
data class ServerSettingsState(
    val settings: ServerSettings? = null,
    val isBusy: Boolean = false,
    val dialog: ServerSettingsDialog? = null,
    val message: UiText? = null,
)

sealed interface ServerSettingsAction {
    data class OnUseServerChange(val useServer: Boolean) : ServerSettingsAction
    data class OnBiometricChange(val enabled: Boolean) : ServerSettingsAction
    data class OnSignOutClick(val everywhere: Boolean) : ServerSettingsAction
    data object OnDialogConfirm : ServerSettingsAction
    data object OnDialogDismiss : ServerSettingsAction
}
