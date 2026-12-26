package com.example.feature.auth.ui.common

import com.example.auth.biometric.BiometricChallenge
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.BioEnrollmentPending
import com.example.feature.auth.model.domain.BiometricEnrollment
import com.example.feature.auth.model.domain.BiometricEnrollmentStep
import com.example.feature.auth.model.domain.CompleteSignInInput
import com.example.feature.auth.model.domain.StagedSignIn
import com.example.feature.auth.usecase.CompleteSignInUseCase
import com.example.feature.auth.usecase.PrepareBiometricEnrollmentUseCase
import com.example.presentation.biometric.BiometricPromptResult
import com.example.shared.lib.awaitOutcome
import javax.inject.Inject

/**
 * The steps after a password sign in succeeded: offer fingerprint sign-in → prompt → activate the session. Each call
 * returns the next [BiometricEnrollmentStep] for the ViewModel to show; the decisions are in the use cases. One instance per ViewModel:
 * it holds the staged sign in and the password **in memory only**, until the session is activated.
 */
class BiometricEnrollmentFlow @Inject constructor(
    private val prepareEnrollment: PrepareBiometricEnrollmentUseCase,
    private val completeSignIn: CompleteSignInUseCase,
) {
    private var pending: BioEnrollmentPending? = null

    suspend fun start(staged: StagedSignIn, password: String): BiometricEnrollmentStep {
        pending = BioEnrollmentPending(
            staged = staged,
            password = password
        )
        return if (staged.offerBiometric) BiometricEnrollmentStep.Offer else finish()
    }

    suspend fun accept(): BiometricEnrollmentStep {
        val current = pending ?: return BiometricEnrollmentStep.Done
        return when (val output = prepareEnrollment(Unit).awaitOutcome()) {
            is UseCaseOutputWithStatus.Success -> {
                current.challenge = output.result
                BiometricEnrollmentStep.Prompt(output.result.cipher)
            }
            // No usable biometric after all: just sign in.
            else -> finish()
        }
    }

    suspend fun decline(): BiometricEnrollmentStep = finish(declined = true)

    suspend fun onPromptResult(result: BiometricPromptResult): BiometricEnrollmentStep {
        val challenge = pending?.challenge
        return finish(enroll = result == BiometricPromptResult.SUCCEEDED && challenge != null)
    }

    private suspend fun finish(
        enroll: Boolean = false,
        declined: Boolean = false
    ): BiometricEnrollmentStep {
        val current = pending ?: return BiometricEnrollmentStep.Done
        val enrollment =
            current.challenge?.takeIf { enroll }?.let { BiometricEnrollment(it, current.password) }
        return when (val output = completeSignIn(
            CompleteSignInInput(
                current.staged,
                enrollment,
                declined
            )
        ).awaitOutcome()) {
            is UseCaseOutputWithStatus.Failed -> BiometricEnrollmentStep.Failed(output.error)
            else -> {
                pending = null
                BiometricEnrollmentStep.Done
            }
        }
    }
}
