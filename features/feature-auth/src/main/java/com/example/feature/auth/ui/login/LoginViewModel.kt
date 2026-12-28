package com.example.feature.auth.ui.login

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.auth.biometric.BiometricChallenge
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.AuthValidation
import com.example.feature.auth.model.domain.BiometricEnrollmentStep
import com.example.feature.auth.model.domain.BiometricPurpose
import com.example.feature.auth.model.domain.FormErrors
import com.example.feature.auth.model.domain.LoginAction
import com.example.feature.auth.model.domain.LoginEvent
import com.example.feature.auth.model.domain.LoginInput
import com.example.feature.auth.model.domain.LoginState
import com.example.feature.auth.model.domain.ServerConnection
import com.example.feature.auth.model.domain.isConnectionProblem
import com.example.feature.auth.model.domain.toFormErrors
import com.example.feature.auth.ui.common.BiometricEnrollmentFlow
import com.example.feature.auth.ui.common.ServerConnectionWatcher
import com.example.domain.Error
import com.example.feature.auth.usecase.BiometricSignInUseCase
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
    private val enrollment: BiometricEnrollmentFlow,
    private val observeBiometricSignInUseCase: ObserveBiometricSignInUseCase,
    private val prepareBiometricSignInUseCase: PrepareBiometricSignInUseCase,
    private val biometricSignInUseCase: BiometricSignInUseCase,
    private val connection: ServerConnectionWatcher,
) : ViewModel() {

    companion object {
        private const val KEY_EMAIL = "login.email"
        private const val KEY_AUTO_PROMPTED = "login.biometricAutoPrompted"
    }

    private val _state = MutableStateFlow(
        LoginState(email = savedStateHandle[KEY_EMAIL] ?: "").let {
            it.copy(
                canSubmit = AuthValidation.canSubmitLogin(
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
        observeBiometricSignInUseCase(Unit)
            .onEach { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Success -> _state.update { it.copy(biometricEmail = output.result) }
                    is UseCaseOutputWithStatus.Progress,
                    is UseCaseOutputWithStatus.Failed -> Unit
                }
            }
            .launchIn(viewModelScope)
        connection.banner
            .onEach { banner -> _state.update { it.copy(connectionBanner = banner) } }
            .launchIn(viewModelScope)
        // The fingerprint prompt opens by itself once per screen, and only with the server reachable: offline it could
        // only fail, so it waits until the connection is back.
        combine(
            _state.map { it.biometricEmail }.distinctUntilChanged(),
            connection.connection
        ) { email, server ->
            !email.isNullOrBlank() && server == ServerConnection.REACHABLE
        }
            .onEach { ready ->
                if (ready && savedStateHandle.get<Boolean>(KEY_AUTO_PROMPTED) != true) {
                    savedStateHandle[KEY_AUTO_PROMPTED] = true
                    startBiometricSignIn()
                }
            }
            .launchIn(viewModelScope)
        connection.start(viewModelScope)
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
            LoginAction.OnRetryConnection -> connection.retry(viewModelScope)
        }
    }

    private fun updateForm(transform: (LoginState) -> LoginState) =
        _state.update { current ->
            transform(current).let {
                it.copy(
                    canSubmit = !it.isSubmitting && AuthValidation.canSubmitLogin(
                        it.email,
                        it.password
                    )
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

                    is UseCaseOutputWithStatus.Failed -> fail(output.error)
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

                    is UseCaseOutputWithStatus.Failed -> fail(output.error)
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
                            is UseCaseOutputWithStatus.Failed -> fail(output.error)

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
            is BiometricEnrollmentStep.Failed -> fail(step.error)
        }
    }

    /** No connection goes to the banner, which retries when the network is back; anything else under the form. */
    private fun fail(error: Error) {
        if (error.isConnectionProblem()) {
            setSubmitting(submitting = false, errors = FormErrors())
            connection.onConnectionFailed(viewModelScope)
        } else {
            setSubmitting(submitting = false, errors = error.toFormErrors(isRegistration = false))
        }
    }

    private fun setSubmitting(submitting: Boolean, errors: FormErrors) = _state.update {
        it.copy(
            isSubmitting = submitting,
            errors = errors,
            canSubmit = !submitting && AuthValidation.canSubmitLogin(
                email = it.email,
                password = it.password
            )
        )
    }

    private fun send(event: LoginEvent) {
        viewModelScope.launch { _events.send(event) }
    }
}
