package com.example.feature.auth.usecase

import com.example.auth.biometric.BiometricCredentialStore
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.shared.lib.FlowUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * Turns fingerprint sign-in off (deletes the saved password and stops offering it), or back on: then the next
 * password sign in offers it again.
 */
class SetBiometricSignInUseCase @Inject constructor(
    private val store: BiometricCredentialStore,
) : FlowUseCase<Boolean, Boolean, Boolean>() {

    override suspend fun flowWork(input: Boolean): Flow<Boolean> = flow {
        if (input) {
            store.setDeclined(declined = false)
        } else {
            store.clear()
            store.setDeclined(declined = true)
        }
        emit(input)
    }

    override suspend fun onSucceedDataHandling(intermediate: Boolean) =
        UseCaseOutputWithStatus.Success(intermediate)
}
