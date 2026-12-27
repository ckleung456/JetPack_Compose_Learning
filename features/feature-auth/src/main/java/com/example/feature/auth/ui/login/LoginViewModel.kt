package com.example.feature.auth.ui.login

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.auth.biometric.BiometricChallenge
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.BiometricEnrollmentStep
import com.example.feature.auth.model.domain.BiometricPurpose
import com.example.feature.auth.model.domain.FormErrors
import com.example.feature.auth.model.domain.LoginAction
import com.example.feature.auth.model.domain.LoginEvent
import com.example.feature.auth.model.domain.LoginInput
import com.example.feature.auth.model.domain.LoginState
import com.example.feature.auth.model.domain.toFormErrors
import com.example.feature.auth.ui.common.BiometricEnrollmentFlow
import com.example.feature.auth.usecase.BiometricSignInUseCase
import com.example.feature.auth.usecase.CheckLoginFormUseCase
import com.example.feature.auth.usecase.LoginUseCase
import com.example.feature.auth.usecase.ObserveBiometricSignInUseCase
import com.example.feature.auth.usecase.PrepareBiometricSignInUseCase
import com.example.presentation.biometric.BiometricPromptResult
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
import javax.inject.Inject

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val loginUseCase: LoginUseCase,
    private val formUseCase: CheckLoginFormUseCase,
    private val enrollment: BiometricEnrollmentFlow,
    private val observeBiometricSignInUseCase: ObserveBiometricSignInUseCase,
    private val prepareBiometricSignInUseCase: PrepareBiometricSignInUseCase,
    private val biometricSignInUseCase: BiometricSignInUseCase,
) : ViewModel() {

    companion object {
        private const val KEY_EMAIL = "login.email"
        private const val KEY_AUTO_PROMPTED = "login.biometricAutoPrompted"
    }

    private val _state = MutableStateFlow(
        LoginState(email = savedStateHandle[KEY_EMAIL] ?: "").let {
            it.copy(
                canSubmit = formUseCase(
                    it.email,
                    it.password
                )
            )
        }
    )
    val state: StateFlow<LoginState> = _state.asStateFlow()

    private val _events = Channel<LoginEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var pendingPrompt: Pair<BiometricPurpose, BiometricChallenge?>? = null

    init {
        viewModelScope.launch {
            observeBiometricSignInUseCase(Unit).collect { output ->
                if (output !is UseCaseOutputWithStatus.Success) return@collect
                val email = output.result
                _state.update { it.copy(biometricEmail = email) }
                if (!email.isNullOrBlank() && savedStateHandle.get<Boolean>(KEY_AUTO_PROMPTED) != true) {
                    savedStateHandle[KEY_AUTO_PROMPTED] = true
                    startBiometricSignIn()
                }
            }
        }
    }

    fun onAction(action: LoginAction) {
        when (action) {
            is LoginAction.OnEmailChange -> {
                savedStateHandle[KEY_EMAIL] = action.email
                updateForm {
                    it.copy(
                        email = action.email,
                        errors = it.errors.copy(email = null, form = null)
                    )
                }
            }

            is LoginAction.OnPasswordChange ->
                updateForm {
                    it.copy(
                        password = action.password,
                        errors = it.errors.copy(password = null, form = null)
                    )
                }

            LoginAction.OnTogglePasswordVisibility -> _state.update {
                it.copy(isPasswordVisible = !it.isPasswordVisible)
            }

            LoginAction.OnSubmit -> submit()
            LoginAction.OnRegisterClick -> send(event = LoginEvent.NavigateToRegister)
            LoginAction.OnBiometricSignInClick -> startBiometricSignIn()
            LoginAction.OnEnableBiometricClick -> step { enrollment.accept() }
            LoginAction.OnDeclineBiometricClick -> step { enrollment.decline() }
            is LoginAction.OnBiometricResult -> onBiometricResult(result = action.result)
        }
    }

    private fun updateForm(transform: (LoginState) -> LoginState) =
        _state.update { current ->
            transform(current).let {
                it.copy(
                    canSubmit = !it.isSubmitting && formUseCase(it.email, it.password)
                )
            }
        }

    private fun submit() {
        val current = _state.value
        if (!current.canSubmit) return
        viewModelScope.launch {
            loginUseCase(
                input = LoginInput(
                    email = current.email,
                    password = current.password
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

                    is UseCaseOutputWithStatus.Failed -> setSubmitting(
                        submitting = false,
                        errors = output.error.toFormErrors(isRegistration = false)
                    )
                }
            }
        }
    }

    private fun startBiometricSignIn() {
        if (_state.value.isSubmitting) return
        viewModelScope.launch {
            prepareBiometricSignInUseCase(input = Unit).collect { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Progress -> setSubmitting(
                        submitting = true,
                        errors = FormErrors()
                    )

                    is UseCaseOutputWithStatus.Success -> {
                        pendingPrompt = BiometricPurpose.SIGN_IN to output.result
                        send(
                            event = LoginEvent.ShowBiometricPrompt(
                                cipher = output.result.cipher,
                                purpose = BiometricPurpose.SIGN_IN
                            )
                        )
                    }

                    is UseCaseOutputWithStatus.Failed -> setSubmitting(
                        submitting = false,
                        errors = output.error.toFormErrors(
                            isRegistration = false
                        )
                    )
                }
            }
        }
    }

    private fun onBiometricResult(result: BiometricPromptResult) {
        val (purpose, challenge) = pendingPrompt ?: return
        pendingPrompt = null
        when (purpose) {
            BiometricPurpose.ENROLL -> step { enrollment.onPromptResult(result) }
            BiometricPurpose.SIGN_IN -> {
                if (result != BiometricPromptResult.SUCCEEDED || challenge == null) {
                    setSubmitting(
                        submitting = false,
                        errors = FormErrors()
                    ) // back to the password form, nothing to report
                    return
                }
                viewModelScope.launch {
                    biometricSignInUseCase(
                        input = challenge
                    ).collect { output ->
                        when (output) {
                            is UseCaseOutputWithStatus.Failed -> setSubmitting(
                                submitting = false,
                                errors = output.error.toFormErrors(isRegistration = false)
                            )

                            else -> Unit
                        }
                    }
                }
            }
        }
    }

    private fun step(next: () -> Flow<BiometricEnrollmentStep>) {
        _state.update { it.copy(isBiometricOfferShown = false) }
        next().onEach { step -> handle(step = step) }.launchIn(viewModelScope)
    }

    private fun handle(step: BiometricEnrollmentStep) {
        when (step) {
            BiometricEnrollmentStep.Offer -> _state.update { it.copy(isBiometricOfferShown = true) }
            is BiometricEnrollmentStep.Prompt -> {
                pendingPrompt = BiometricPurpose.ENROLL to null
                send(
                    event = LoginEvent.ShowBiometricPrompt(
                        cipher = step.cipher,
                        purpose = BiometricPurpose.ENROLL
                    )
                )
            }

            BiometricEnrollmentStep.Working -> setSubmitting(
                submitting = true,
                errors = FormErrors()
            )

            BiometricEnrollmentStep.Done -> Unit
            is BiometricEnrollmentStep.Failed -> setSubmitting(
                submitting = false,
                errors = step.error.toFormErrors(isRegistration = false)
            )
        }
    }

    private fun setSubmitting(submitting: Boolean, errors: FormErrors) = _state.update {
        it.copy(
            isSubmitting = submitting,
            errors = errors,
            canSubmit = !submitting && formUseCase(email = it.email, password = it.password)
        )
    }

    private fun send(event: LoginEvent) {
        viewModelScope.launch { _events.send(event) }
    }
}
