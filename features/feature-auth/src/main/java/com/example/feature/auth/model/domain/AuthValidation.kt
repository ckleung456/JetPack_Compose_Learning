package com.example.feature.auth.model.domain

import com.example.auth.model.AuthField
import com.example.domain.Names

/** Client-side checks, matching the server's (server/chat-relay/src/http/routes/validation.ts). */
object AuthValidation {
    const val MIN_PASSWORD_LENGTH = 8
    const val MAX_PASSWORD_LENGTH = 128
    const val MAX_DISPLAY_NAME_LENGTH = 24
    private const val MAX_EMAIL_LENGTH = 254

    // Shape only (something@something.tld); whether it exists is for a verification email to tell.
    private val EMAIL = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

    fun normalizeEmail(raw: String): String = raw.trim().lowercase()

    fun isValidEmail(email: String) = email.length <= MAX_EMAIL_LENGTH && EMAIL.matches(email)

    fun isValidPassword(password: String) =
        password.length in MIN_PASSWORD_LENGTH..MAX_PASSWORD_LENGTH

    /** The server's rule ([Names.clean]): invisible characters out, whitespace collapsed, trimmed. Emoji stay. */
    fun cleanDisplayName(raw: String): String = Names.clean(raw)

    fun isValidDisplayName(name: String) =
        name.isNotEmpty() && name.length <= MAX_DISPLAY_NAME_LENGTH

    /** Whether the sign-in form can be sent: both fields filled. The fields are checked when it is. */
    fun canSubmitLogin(email: String, password: String): Boolean =
        email.isNotBlank() && password.isNotEmpty()

    /** Whether the registration form can be sent: every field filled. The fields are checked when it is. */
    fun canSubmitRegister(displayName: String, email: String, password: String): Boolean =
        displayName.isNotBlank() && email.isNotBlank() && password.isNotEmpty()

    /** The first field that is invalid for registration, or null. */
    fun firstInvalid(email: String, password: String, displayName: String): AuthField? = when {
        !isValidDisplayName(displayName) -> AuthField.DISPLAY_NAME
        !isValidEmail(email) -> AuthField.EMAIL
        !isValidPassword(password) -> AuthField.PASSWORD
        else -> null
    }
}
