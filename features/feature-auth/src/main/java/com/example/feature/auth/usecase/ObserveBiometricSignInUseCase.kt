package com.example.feature.auth.usecase

import com.example.auth.biometric.BiometricCredentialStore
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.shared.lib.FlowUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** The email fingerprint sign-in is set up for on this device, or null (not set up, or no usable biometric). */
class ObserveBiometricSignInUseCase @Inject constructor(
    private val store: BiometricCredentialStore,
) : FlowUseCase<Unit, String?, String?>() {

    override suspend fun flowWork(input: Unit): Flow<String?> =
        store.enrolledEmail.map { email -> email?.takeIf { store.isDeviceCapable() } }

    override suspend fun onSucceedDataHandling(intermediate: String?) =
        UseCaseOutputWithStatus.Success(intermediate)
}
