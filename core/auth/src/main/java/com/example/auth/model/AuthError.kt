package com.example.auth.model

import com.example.domain.DataError
import com.example.domain.Kind

enum class AuthField { EMAIL, PASSWORD, DISPLAY_NAME }

sealed interface AuthError : DataError {

    data object InvalidCredentials : AuthError {
        override val kind = Kind.HTTP
        override val message: String? = null
    }

    /** The account's current password, asked again for a password change or account deletion, was wrong. */
    data object WrongPassword : AuthError {
        override val kind = Kind.HTTP
        override val message: String? = null
    }

    data object EmailTaken : AuthError {
        override val kind = Kind.HTTP
        override val message: String? = null
    }

    data object RequestInProgress : AuthError {
        override val kind = Kind.HTTP
        override val message: String? = null
    }

    data object SessionExpired : AuthError {
        override val kind = Kind.HTTP
        override val message: String? = null
    }

    data class RateLimited(val retryAfterSeconds: Long) : AuthError {
        override val kind = Kind.HTTP
        override val message: String? = null
    }

    data class Validation(val field: AuthField) : AuthError {
        override val kind = Kind.UNEXPECTED
        override val message: String? = null
    }

    data object Network : AuthError {
        override val kind = Kind.NETWORK
        override val message: String? = null
    }

    data object InsecureConnection : AuthError {
        override val kind = Kind.NETWORK
        override val message: String? = null
    }

    data class Server(val code: String, override val message: String?) : AuthError {
        override val kind = Kind.HTTP
    }
}
