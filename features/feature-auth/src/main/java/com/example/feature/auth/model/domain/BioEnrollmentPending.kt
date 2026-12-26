package com.example.feature.auth.model.domain

import com.example.auth.biometric.BiometricChallenge

internal data class BioEnrollmentPending(
    val staged: StagedSignIn,
    val password: String,
    var challenge: BiometricChallenge? = null
)
