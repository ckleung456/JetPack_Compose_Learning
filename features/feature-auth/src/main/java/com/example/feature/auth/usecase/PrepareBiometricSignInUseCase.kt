package com.example.feature.auth.usecase

import com.example.auth.biometric.BiometricChallenge
import com.example.auth.biometric.BiometricCredentialStore
import com.example.auth.biometric.BiometricError
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.shared.lib.FlowUseCase
import com.example.shared.lib.getOrThrow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * A cipher for reading the saved password. Fails with [BiometricError.Invalidated] when fingerprints changed since
 * setting it up (the saved password is then deleted; sign in with the password once to set it up again).
 */
class PrepareBiometricSignInUseCase @Inject constructor(
    private val store: BiometricCredentialStore,
) : FlowUseCase<Unit, BiometricChallenge, BiometricChallenge>() {

    override suspend fun flowWork(input: Unit): Flow<BiometricChallenge> =
        flow { emit(store.prepareDecrypt().getOrThrow()) }

    override suspend fun onSucceedDataHandling(intermediate: BiometricChallenge) =
        UseCaseOutputWithStatus.Success(intermediate)
}
