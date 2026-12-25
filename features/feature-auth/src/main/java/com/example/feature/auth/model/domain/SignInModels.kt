package com.example.feature.auth.model.domain

import com.example.auth.biometric.BiometricChallenge
import com.example.auth.model.AuthGrant

data class StagedSignIn(val grant: AuthGrant, val email: String, val offerBiometric: Boolean)

data class BiometricEnrollment(val challenge: BiometricChallenge, val password: String)

data class CompleteSignInInput(
    val staged: StagedSignIn,
    val enrollment: BiometricEnrollment? = null,
    val declined: Boolean = false,
)
