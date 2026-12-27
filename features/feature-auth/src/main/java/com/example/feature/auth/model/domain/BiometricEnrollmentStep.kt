package com.example.feature.auth.model.domain

import com.example.domain.Error
import javax.crypto.Cipher

sealed interface BiometricEnrollmentStep {
    /** A step is running (preparing the key, activating the session): keep the form busy. */
    data object Working : BiometricEnrollmentStep

    /** Ask "Enable fingerprint sign-in?". */
    data object Offer : BiometricEnrollmentStep

    /** Show the system prompt for [cipher]. */
    data class Prompt(val cipher: Cipher) : BiometricEnrollmentStep

    /** Signed in; the app takes over. */
    data object Done : BiometricEnrollmentStep

    data class Failed(val error: Error) : BiometricEnrollmentStep
}