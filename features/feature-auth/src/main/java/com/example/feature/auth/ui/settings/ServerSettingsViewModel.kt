package com.example.feature.auth.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.auth.biometric.BiometricChallenge
import com.example.auth.mode.AppMode
import com.example.auth.model.AuthError
import com.example.domain.Error
import com.example.domain.assistant.AppDestination
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.R
import com.example.feature.auth.model.domain.ServerModeError
import com.example.feature.auth.model.domain.ServerSettingsAction
import com.example.feature.auth.model.domain.ServerSettingsDialog
import com.example.feature.auth.model.domain.ServerSettingsEvent
import com.example.feature.auth.model.domain.ServerSettingsState
import com.example.feature.auth.model.domain.toFormErrors
import com.example.feature.auth.usecase.ChangePasswordInput
import com.example.feature.auth.usecase.ChangePasswordUseCase
import com.example.feature.auth.usecase.DeleteAccountUseCase
import com.example.feature.auth.usecase.HandleServerModeCommandUseCase
import com.example.feature.auth.usecase.PrepareBiometricEnrollmentUseCase
import com.example.feature.auth.usecase.SaveBiometricPasswordInput
import com.example.feature.auth.usecase.SaveBiometricPasswordUseCase
import com.example.feature.auth.usecase.ObserveServerSettingsUseCase
import com.example.feature.auth.usecase.SetBiometricSignInUseCase
import com.example.feature.auth.usecase.SetServerModeUseCase
import com.example.feature.auth.usecase.SignOutAccountUseCase
import com.example.presentation.biometric.BiometricPromptResult
import com.example.presentation.model.UiText
import com.example.shared.lib.assistant.ObserveAssistantCommandsUseCase
import com.example.shared.lib.assistant.ReportAssistantOutcomeUseCase
import com.example.shared.lib.awaitOutcome
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ServerSettingsViewModel @Inject constructor(
    observeSettingsUseCase: ObserveServerSettingsUseCase,
    observeAssistantCommandsUseCase: ObserveAssistantCommandsUseCase,
    private val reportAssistantOutcomeUseCase: ReportAssistantOutcomeUseCase,
    private val handleServerModeCommandUseCase: HandleServerModeCommandUseCase,
    private val setServerModeUseCase: SetServerModeUseCase,
    private val setBiometricSignInUseCase: SetBiometricSignInUseCase,
    private val signOutAccountUseCase: SignOutAccountUseCase,
    private val changePasswordUseCase: ChangePasswordUseCase,
    private val deleteAccountUseCase: DeleteAccountUseCase,
    private val prepareBiometricEnrollmentUseCase: PrepareBiometricEnrollmentUseCase,
    private val saveBiometricPasswordUseCase: SaveBiometricPasswordUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(ServerSettingsState())
    val state: StateFlow<ServerSettingsState> = _state.asStateFlow()

    private val _events = Channel<ServerSettingsEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    /**
     * After a password change: the new password and the cipher waiting for the fingerprint prompt, to save it for
     * fingerprint sign-in. In memory only, and dropped as soon as the prompt ends.
     */
    private var reEnrollment: Pair<BiometricChallenge, String>? = null

    init {
        observeSettingsUseCase(Unit)
            .onEach { output ->
                if (output is UseCaseOutputWithStatus.Success) _state.update { it.copy(settings = output.result) }
            }
            .launchIn(viewModelScope)
        // Settings holds one slot for assistant commands; this section takes the server mode ones.
        observeAssistantCommandsUseCase(AppDestination.SETTINGS)
            .onEach { command ->
                viewModelScope.launch {
                    reportAssistantOutcomeUseCase(
                        handleServerModeCommandUseCase(command)
                    )
                }
            }
            .launchIn(viewModelScope)
    }

    fun onAction(action: ServerSettingsAction) {
        // The prompt's answer comes while the section is busy saving: it is what it waits for.
        if (action is ServerSettingsAction.OnBiometricResult) return onBiometricResult(action.result)
        if (_state.value.isBusy) return
        when (action) {
            is ServerSettingsAction.OnUseServerChange ->
                if (action.useServer) {
                    switchMode(AppMode.SERVER)
                } else {
                    _state.update {
                        it.copy(
                            dialog = ServerSettingsDialog.ConfirmUseLocal,
                            message = null
                        )
                    }
                }

            is ServerSettingsAction.OnBiometricChange -> run(UiText.StringResource(R.string.settings_biometric_failed)) {
                setBiometricSignInUseCase(action.enabled).awaitOutcome()
            }

            is ServerSettingsAction.OnSignOutClick ->
                _state.update {
                    it.copy(
                        dialog = ServerSettingsDialog.ConfirmSignOut(action.everywhere),
                        message = null
                    )
                }

            ServerSettingsAction.OnDialogDismiss -> _state.update {
                // A request on its way can't be called back: the dialog stays until it answers.
                if (it.dialog.isSubmitting()) it else it.copy(dialog = null)
            }

            ServerSettingsAction.OnDialogConfirm -> when (val dialog = _state.value.dialog) {
                ServerSettingsDialog.ConfirmUseLocal -> switchMode(AppMode.LOCAL)
                is ServerSettingsDialog.ConfirmSignOut -> run(null) {
                    signOutAccountUseCase(dialog.everywhere).awaitOutcome()
                }

                is ServerSettingsDialog.ChangePassword -> if (dialog.canSubmit) changePassword(dialog)
                is ServerSettingsDialog.DeleteAccount -> if (dialog.canSubmit) deleteAccount(dialog)
                null -> Unit
            }

            ServerSettingsAction.OnChangePasswordClick ->
                _state.update { it.copy(dialog = ServerSettingsDialog.ChangePassword(), message = null, notice = null) }

            is ServerSettingsAction.OnCurrentPasswordChange -> updateDialog<ServerSettingsDialog.ChangePassword> {
                it.copy(currentPassword = action.value, currentError = null, formError = null)
            }

            is ServerSettingsAction.OnNewPasswordChange -> updateDialog<ServerSettingsDialog.ChangePassword> {
                it.copy(newPassword = action.value, newError = null, formError = null)
            }

            ServerSettingsAction.OnDeleteAccountClick ->
                _state.update { it.copy(dialog = ServerSettingsDialog.DeleteAccount(), message = null, notice = null) }

            is ServerSettingsAction.OnDeletePasswordChange -> updateDialog<ServerSettingsDialog.DeleteAccount> {
                it.copy(password = action.value, passwordError = null, formError = null)
            }

            is ServerSettingsAction.OnBiometricResult -> Unit // handled above
        }
    }

    private fun changePassword(dialog: ServerSettingsDialog.ChangePassword) {
        _state.update { it.copy(dialog = dialog.copy(isSubmitting = true, formError = null)) }
        viewModelScope.launch {
            val input = ChangePasswordInput(dialog.currentPassword, dialog.newPassword)
            when (val output = changePasswordUseCase(input).awaitOutcome()) {
                is UseCaseOutputWithStatus.Success -> {
                    _state.update {
                        it.copy(dialog = null, notice = UiText.StringResource(R.string.settings_password_changed))
                    }
                    if (output.result.reEnrollBiometric) reEnroll(dialog.newPassword)
                }

                is UseCaseOutputWithStatus.Failed -> {
                    val errors = output.error.toFormErrors(isRegistration = true)
                    updateDialog<ServerSettingsDialog.ChangePassword> {
                        // A wrong password is the current one; a too short one, the new one.
                        val wrongCurrent = output.error == AuthError.WrongPassword
                        it.copy(
                            isSubmitting = false,
                            currentError = errors.password.takeIf { wrongCurrent },
                            newError = errors.password.takeIf { !wrongCurrent },
                            formError = errors.form,
                        )
                    }
                }

                else -> Unit
            }
        }
    }

    /** Fingerprint sign-in was on: ask for the fingerprint to save the new password, so it stays on. */
    private suspend fun reEnroll(newPassword: String) {
        val output = prepareBiometricEnrollmentUseCase(Unit).awaitOutcome()
        if (output !is UseCaseOutputWithStatus.Success) {
            _state.update { it.copy(notice = UiText.StringResource(R.string.settings_password_changed_biometric_off)) }
            return
        }
        reEnrollment = output.result to newPassword
        _state.update { it.copy(isBusy = true) }
        _events.send(ServerSettingsEvent.ShowBiometricPrompt(output.result.cipher))
    }

    private fun onBiometricResult(result: BiometricPromptResult) {
        val (challenge, password) = reEnrollment ?: return
        reEnrollment = null
        viewModelScope.launch {
            val saved = result == BiometricPromptResult.SUCCEEDED &&
                saveBiometricPasswordUseCase(SaveBiometricPasswordInput(challenge, password)).awaitOutcome() is
                    UseCaseOutputWithStatus.Success
            _state.update {
                it.copy(
                    isBusy = false,
                    notice = UiText.StringResource(
                        if (saved) R.string.settings_password_changed else R.string.settings_password_changed_biometric_off
                    ),
                )
            }
        }
    }

    private fun deleteAccount(dialog: ServerSettingsDialog.DeleteAccount) {
        _state.update { it.copy(dialog = dialog.copy(isSubmitting = true, formError = null)) }
        viewModelScope.launch {
            // On success the session ends and the app goes back to sign in; this section is gone with it.
            val output = deleteAccountUseCase(dialog.password).awaitOutcome()
            if (output is UseCaseOutputWithStatus.Failed) {
                val errors = output.error.toFormErrors(isRegistration = false)
                updateDialog<ServerSettingsDialog.DeleteAccount> {
                    it.copy(isSubmitting = false, passwordError = errors.password, formError = errors.form)
                }
            } else {
                _state.update { it.copy(dialog = null) }
            }
        }
    }

    private inline fun <reified D : ServerSettingsDialog> updateDialog(crossinline change: (D) -> D) =
        _state.update { state -> (state.dialog as? D)?.let { state.copy(dialog = change(it)) } ?: state }

    private fun ServerSettingsDialog?.isSubmitting() = when (this) {
        is ServerSettingsDialog.ChangePassword -> isSubmitting
        is ServerSettingsDialog.DeleteAccount -> isSubmitting
        else -> false
    }

    private fun switchMode(mode: AppMode) = run(null) {
        setServerModeUseCase(mode).awaitOutcome()
    }

    private fun run(fallback: UiText?, block: suspend () -> UseCaseOutputWithStatus<*>) {
        _state.update { it.copy(isBusy = true, dialog = null, message = null, notice = null) }
        viewModelScope.launch {
            val output = block()
            val message = (output as? UseCaseOutputWithStatus.Failed)?.let {
                fallback ?: it.error.toMessage()
            }
            _state.update { it.copy(isBusy = false, message = message) }
        }
    }

    private fun Error.toMessage(): UiText? = when (this) {
        is ServerModeError.Unreachable -> UiText.StringResource(
            if (insecure) {
                R.string.settings_server_insecure
            } else {
                R.string.settings_server_unreachable
            },
            serverUrl
        )

        else -> toFormErrors(isRegistration = false).form
    }
}
