package com.example.auth.model

import com.example.domain.DataError
import com.example.domain.Kind

/** Which form field a [AuthError.Validation] is about. */
enum class AuthField { EMAIL, PASSWORD, DISPLAY_NAME }

/** Why an auth operation failed. */
sealed interface AuthError : DataError {

    /** Wrong email or password (the server doesn't say which). */
    data object InvalidCredentials : AuthError {
        override val kind = Kind.HTTP
        override val message: String? = null
    }

    data object EmailTaken : AuthError {
        override val kind = Kind.HTTP
        override val message: String? = null
    }

    /**
     * The same submission (Idempotency-Key) is still being handled by the server, e.g. the app gave up waiting and
     * retried while the first attempt was still running. Retrying shortly after gets its result.
     */
    data object RequestInProgress : AuthError {
        override val kind = Kind.HTTP
        override val message: String? = null
    }

    /** The session ended (signed out elsewhere, refresh token expired or reused): sign in again. */
    data object SessionExpired : AuthError {
        override val kind = Kind.HTTP
        override val message: String? = null
    }

    /** Too many attempts; try again after [retryAfterSeconds]. */
    data class RateLimited(val retryAfterSeconds: Long) : AuthError {
        override val kind = Kind.HTTP
        override val message: String? = null
    }

    /** Input the server (or the client-side check) rejected. */
    data class Validation(val field: AuthField) : AuthError {
        override val kind = Kind.UNEXPECTED
        override val message: String? = null
    }

    /** No connection to the server. */
    data object Network : AuthError {
        override val kind = Kind.NETWORK
        override val message: String? = null
    }

    /** Anything else the server said, e.g. a 5xx. */
    data class Server(val code: String, override val message: String?) : AuthError {
        override val kind = Kind.HTTP
    }
}
