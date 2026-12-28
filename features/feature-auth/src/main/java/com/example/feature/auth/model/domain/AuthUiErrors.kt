package com.example.feature.auth.model.domain

import androidx.compose.runtime.Immutable
import com.example.auth.biometric.BiometricError
import com.example.auth.model.AuthError
import com.example.auth.model.AuthField
import com.example.domain.Error
import com.example.feature.auth.R
import com.example.presentation.model.UiText

@Immutable
data class FormErrors(
    val displayName: UiText? = null,
    val email: UiText? = null,
    val password: UiText? = null,
    val form: UiText? = null,
)

/**
 * No connection to the server, or one that couldn't be verified. The sign-in screens show these in their connection
 * banner instead of under the form.
 */
fun Error.isConnectionProblem(): Boolean =
    this == AuthError.Network || this == AuthError.InsecureConnection

fun Error.toFormErrors(isRegistration: Boolean): FormErrors = when (this) {
    is AuthError.Validation -> when (field) {
        AuthField.EMAIL -> FormErrors(email = UiText.StringResource(R.string.auth_error_email))
        AuthField.DISPLAY_NAME -> FormErrors(
            displayName = UiText.StringResource(
                R.string.auth_error_display_name,
                AuthValidation.MAX_DISPLAY_NAME_LENGTH
            )
        )

        AuthField.PASSWORD -> FormErrors(
            password = if (isRegistration) {
                UiText.StringResource(
                    R.string.auth_error_password_short,
                    AuthValidation.MIN_PASSWORD_LENGTH
                )
            } else {
                UiText.StringResource(R.string.auth_error_password_empty)
            }
        )
    }

    AuthError.EmailTaken -> FormErrors(email = UiText.StringResource(R.string.auth_error_email_taken))
    AuthError.InvalidCredentials -> FormErrors(form = UiText.StringResource(R.string.auth_error_invalid_credentials))
    AuthError.WrongPassword -> FormErrors(password = UiText.StringResource(R.string.auth_error_wrong_password))
    is AuthError.RateLimited -> FormErrors(
        form = UiText.StringResource(R.string.auth_error_rate_limited, retryAfterSeconds.toInt())
    )

    AuthError.Network -> FormErrors(form = UiText.StringResource(R.string.auth_error_network))
    AuthError.InsecureConnection -> FormErrors(form = UiText.StringResource(R.string.auth_error_insecure))
    AuthError.RequestInProgress -> FormErrors(form = UiText.StringResource(R.string.auth_error_in_progress))
    AuthError.SessionExpired -> FormErrors(form = UiText.StringResource(R.string.auth_error_session_expired))
    BiometricError.Invalidated -> FormErrors(form = UiText.StringResource(R.string.auth_error_biometric_invalidated))
    is BiometricError -> FormErrors(form = UiText.StringResource(R.string.auth_error_biometric_failed))
    else -> FormErrors(form = UiText.StringResource(R.string.auth_error_generic))
}
