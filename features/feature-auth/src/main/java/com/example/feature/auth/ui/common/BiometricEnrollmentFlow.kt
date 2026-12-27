package com.example.feature.auth.ui.common

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.BioEnrollmentPending
import com.example.feature.auth.model.domain.BiometricEnrollment
import com.example.feature.auth.model.domain.BiometricEnrollmentStep
import com.example.feature.auth.model.domain.CompleteSignInInput
import com.example.feature.auth.model.domain.StagedSignIn
import com.example.feature.auth.usecase.CompleteSignInUseCase
import com.example.feature.auth.usecase.PrepareBiometricEnrollmentUseCase
import com.example.presentation.biometric.BiometricPromptResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.transform
import javax.inject.Inject

/**
 * The steps after a password sign in succeeded: offer fingerprint sign-in → prompt → activate the session. Each call
 * gives the [BiometricEnrollmentStep]s for the ViewModel to show, one per output of the use case it runs
 * ([BiometricEnrollmentStep.Working] while it runs); the decisions are in the use cases. One instance per ViewModel:
 * it holds the staged sign in and the password **in memory only**, until the session is activated.
 */
class BiometricEnrollmentFlow @Inject constructor(
    private val prepareEnrollment: PrepareBiometricEnrollmentUseCase,
    private val completeSignIn: CompleteSignInUseCase,
) {
    private var pending: BioEnrollmentPending? = null

    fun start(staged: StagedSignIn, password: String): Flow<BiometricEnrollmentStep> {
        pending = BioEnrollmentPending(
            staged = staged,
            password = password
        )
        return if (staged.offerBiometric) flowOf(BiometricEnrollmentStep.Offer) else finish()
    }

    fun accept(): Flow<BiometricEnrollmentStep> {
        val current = pending ?: return flowOf(BiometricEnrollmentStep.Done)
        return prepareEnrollment(Unit).transform { output ->
            when (output) {
                is UseCaseOutputWithStatus.Progress -> emit(BiometricEnrollmentStep.Working)
                is UseCaseOutputWithStatus.Success -> {
                    current.challenge = output.result
                    emit(BiometricEnrollmentStep.Prompt(output.result.cipher))
                }
                // No usable biometric after all: just sign in.
                is UseCaseOutputWithStatus.Failed -> emitAll(finish())
            }
        }
    }

    fun decline(): Flow<BiometricEnrollmentStep> = finish(declined = true)

    fun onPromptResult(result: BiometricPromptResult): Flow<BiometricEnrollmentStep> {
        val challenge = pending?.challenge
        return finish(enroll = result == BiometricPromptResult.SUCCEEDED && challenge != null)
    }

    private fun finish(
        enroll: Boolean = false,
        declined: Boolean = false
    ): Flow<BiometricEnrollmentStep> {
        val current = pending ?: return flowOf(BiometricEnrollmentStep.Done)
        val enrollment =
            current.challenge?.takeIf { enroll }
                ?.let {
                    BiometricEnrollment(
                        challenge = it,
                        password = current.password
                    )
                }
        return completeSignIn(
            input = CompleteSignInInput(
                current.staged,
                enrollment,
                declined
            )
        ).transform { output ->
            when (output) {
                is UseCaseOutputWithStatus.Progress -> emit(BiometricEnrollmentStep.Working)
                is UseCaseOutputWithStatus.Success -> {
                    pending = null
                    emit(BiometricEnrollmentStep.Done)
                }

                is UseCaseOutputWithStatus.Failed -> emit(BiometricEnrollmentStep.Failed(output.error))
            }
        }
    }
}
