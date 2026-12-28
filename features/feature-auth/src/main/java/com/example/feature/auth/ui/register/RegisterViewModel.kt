package com.example.feature.auth.ui.register

import com.example.feature.auth.ui.common.ServerConnectionWatcher
import com.example.feature.auth.model.domain.isConnectionProblem
import com.example.domain.Error
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.AuthValidation
import com.example.feature.auth.model.domain.BiometricEnrollmentStep
import com.example.feature.auth.model.domain.FormErrors
import com.example.feature.auth.model.domain.RegisterAction
import com.example.feature.auth.model.domain.RegisterEvent
import com.example.feature.auth.model.domain.RegisterInput
import com.example.feature.auth.model.domain.RegisterState
import com.example.feature.auth.model.domain.toFormErrors
import com.example.feature.auth.ui.common.BiometricEnrollmentFlow
import com.example.feature.auth.usecase.RegisterUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class RegisterViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val registerUseCase: RegisterUseCase,
    private val enrollment: BiometricEnrollmentFlow,
    private val connection: ServerConnectionWatcher,
) : ViewModel() {

    companion object {
        private const val KEY_NAME = "register.displayName"
        private const val KEY_EMAIL = "register.email"
        private const val KEY_SUBMISSION = "register.submissionKey"
    }

    private val _state = MutableStateFlow(
        RegisterState(
            displayName = savedStateHandle[KEY_NAME] ?: "",
            email = savedStateHandle[KEY_EMAIL] ?: ""
        )
            .let {
                it.copy(
                    canSubmit = AuthValidation.canSubmitRegister(
                        it.displayName,
                        it.email,
                        it.password
                    )
                )
            }
    )
    val state: StateFlow<RegisterState> = _state.asStateFlow()

    private val _events = Channel<RegisterEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        connection.banner
            .onEach { banner -> _state.update { it.copy(connectionBanner = banner) } }
            .launchIn(viewModelScope)
        connection.start(viewModelScope)
    }

    fun onAction(action: RegisterAction) {
        when (action) {
            is RegisterAction.OnDisplayNameChange -> {
                savedStateHandle[KEY_NAME] = action.displayName
                newSubmission()
                updateForm {
                    it.copy(
                        displayName = action.displayName,
                        errors = it.errors.copy(displayName = null, form = null)
                    )
                }
            }

            is RegisterAction.OnEmailChange -> {
                savedStateHandle[KEY_EMAIL] = action.email
                newSubmission()
                updateForm {
                    it.copy(
                        email = action.email,
                        errors = it.errors.copy(email = null, form = null)
                    )
                }
            }

            is RegisterAction.OnPasswordChange ->
                updateForm {
                    it.copy(
                        password = action.password,
                        errors = it.errors.copy(password = null, form = null)
                    )
                }

            RegisterAction.OnTogglePasswordVisibility -> _state.update {
                it.copy(isPasswordVisible = !it.isPasswordVisible)
            }

            RegisterAction.OnSubmit -> submit()
            RegisterAction.OnLoginClick -> viewModelScope.launch {
                _events.send(RegisterEvent.NavigateBack)
            }

            RegisterAction.OnEnableBiometricClick -> step { enrollment.accept() }
            RegisterAction.OnDeclineBiometricClick -> step { enrollment.decline() }
            is RegisterAction.OnBiometricResult -> step {
                enrollment.onPromptResult(result = action.result)
            }

            RegisterAction.OnRetryConnection -> connection.retry(viewModelScope)
        }
    }

    private fun updateForm(transform: (RegisterState) -> RegisterState) = _state.update { current ->
        transform(current).let {
            it.copy(
                canSubmit = !it.isSubmitting &&
                        AuthValidation.canSubmitRegister(
                            displayName = it.displayName,
                            email = it.email,
                            password = it.password
                        )
            )
        }
    }

    private fun submit() {
        val current = _state.value
        if (!current.canSubmit) return
        viewModelScope.launch {
            registerUseCase(
                input = RegisterInput(
                    displayName = current.displayName,
                    email = current.email,
                    password = current.password,
                    submissionKey = submissionKey()
                )
            ).collect { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Progress -> setSubmitting(
                        submitting = true,
                        errors = FormErrors()
                    )

                    is UseCaseOutputWithStatus.Success -> enrollment.start(
                        staged = output.result,
                        password = current.password
                    ).collect { step -> handle(step) }

                    is UseCaseOutputWithStatus.Failed -> fail(output.error)
                }
            }
        }
    }

    private fun submissionKey(): String =
        savedStateHandle[KEY_SUBMISSION] ?: UUID.randomUUID().toString()
            .also { savedStateHandle[KEY_SUBMISSION] = it }

    private fun newSubmission() {
        savedStateHandle.remove<String>(KEY_SUBMISSION)
    }

    private fun step(next: () -> Flow<BiometricEnrollmentStep>) {
        _state.update { it.copy(isBiometricOfferShown = false) }
        next().onEach { step -> handle(step = step) }.launchIn(viewModelScope)
    }

    private fun handle(step: BiometricEnrollmentStep) {
        when (step) {
            BiometricEnrollmentStep.Offer -> _state.update {
                it.copy(isBiometricOfferShown = true)
            }

            is BiometricEnrollmentStep.Prompt -> viewModelScope.launch {
                _events.send(RegisterEvent.ShowBiometricPrompt(step.cipher))
            }

            BiometricEnrollmentStep.Working -> setSubmitting(
                submitting = true,
                errors = FormErrors()
            )

            BiometricEnrollmentStep.Done -> Unit
            is BiometricEnrollmentStep.Failed -> fail(step.error)
        }
    }

    /** No connection goes to the banner, which retries when the network is back; anything else under the form. */
    private fun fail(error: Error) {
        if (error.isConnectionProblem()) {
            setSubmitting(submitting = false, errors = FormErrors())
            connection.onConnectionFailed(viewModelScope)
        } else {
            setSubmitting(submitting = false, errors = error.toFormErrors(isRegistration = true))
        }
    }

    private fun setSubmitting(submitting: Boolean, errors: FormErrors) = _state.update {
        it.copy(
            isSubmitting = submitting,
            errors = errors,
            canSubmit = !submitting && AuthValidation.canSubmitRegister(
                it.displayName,
                it.email,
                it.password
            ),
        )
    }
}
