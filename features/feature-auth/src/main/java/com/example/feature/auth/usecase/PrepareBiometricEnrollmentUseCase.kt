package com.example.feature.auth.usecase

import com.example.auth.biometric.BiometricChallenge
import com.example.auth.biometric.BiometricCredentialStore
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.shared.lib.FlowUseCase
import com.example.shared.lib.getOrThrow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/** A cipher for saving the password, to unlock with the fingerprint prompt. */
class PrepareBiometricEnrollmentUseCase @Inject constructor(
    private val store: BiometricCredentialStore,
) : FlowUseCase<Unit, BiometricChallenge, BiometricChallenge>() {

    override suspend fun flowWork(input: Unit): Flow<BiometricChallenge> =
        flow { emit(store.prepareEncrypt().getOrThrow()) }

    override suspend fun onSucceedDataHandling(intermediate: BiometricChallenge) =
        UseCaseOutputWithStatus.Success(intermediate)
}
