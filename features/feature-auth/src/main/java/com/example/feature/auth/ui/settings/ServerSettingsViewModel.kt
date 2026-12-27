package com.example.feature.auth.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.auth.mode.AppMode
import com.example.domain.Error
import com.example.domain.assistant.AppDestination
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.R
import com.example.feature.auth.model.domain.ServerModeError
import com.example.feature.auth.model.domain.ServerSettingsAction
import com.example.feature.auth.model.domain.ServerSettingsDialog
import com.example.feature.auth.model.domain.ServerSettingsState
import com.example.feature.auth.model.domain.toFormErrors
import com.example.feature.auth.usecase.HandleServerModeCommandUseCase
import com.example.feature.auth.usecase.ObserveServerSettingsUseCase
import com.example.feature.auth.usecase.SetBiometricSignInUseCase
import com.example.feature.auth.usecase.SetServerModeUseCase
import com.example.feature.auth.usecase.SignOutAccountUseCase
import com.example.presentation.model.UiText
import com.example.shared.lib.assistant.ObserveAssistantCommandsUseCase
import com.example.shared.lib.assistant.ReportAssistantOutcomeUseCase
import com.example.shared.lib.awaitOutcome
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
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
) : ViewModel() {

    private val _state = MutableStateFlow(ServerSettingsState())
    val state: StateFlow<ServerSettingsState> = _state.asStateFlow()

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

            ServerSettingsAction.OnDialogDismiss -> _state.update { it.copy(dialog = null) }
            ServerSettingsAction.OnDialogConfirm -> when (val dialog = _state.value.dialog) {
                ServerSettingsDialog.ConfirmUseLocal -> switchMode(AppMode.LOCAL)
                is ServerSettingsDialog.ConfirmSignOut -> run(null) {
                    signOutAccountUseCase(dialog.everywhere).awaitOutcome()
                }

                null -> Unit
            }
        }
    }

    private fun switchMode(mode: AppMode) = run(null) {
        setServerModeUseCase(mode).awaitOutcome()
    }

    private fun run(fallback: UiText?, block: suspend () -> UseCaseOutputWithStatus<*>) {
        _state.update { it.copy(isBusy = true, dialog = null, message = null) }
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
