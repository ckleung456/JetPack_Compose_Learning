package com.example.feature.auth.usecase

import com.example.auth.biometric.BiometricChallenge
import com.example.auth.biometric.BiometricCredentialStore
import com.example.auth.model.AuthError
import com.example.auth.model.SessionState
import com.example.auth.session.SessionStateProvider
import com.example.domain.ErrorExcept
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.shared.lib.FlowUseCase
import com.example.shared.lib.getOrThrow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

data class SaveBiometricPasswordInput(val challenge: BiometricChallenge, val password: String)

/**
 * Saves [SaveBiometricPasswordInput.password] for fingerprint sign-in of the signed-in account, with a [challenge]
 * that passed the prompt. Used after a password change, to keep fingerprint sign-in with the new password.
 */
class SaveBiometricPasswordUseCase @Inject constructor(
    private val sessions: SessionStateProvider,
    private val store: BiometricCredentialStore,
) : FlowUseCase<SaveBiometricPasswordInput, Unit, Unit>() {

    override suspend fun flowWork(input: SaveBiometricPasswordInput): Flow<Unit> = flow {
        val user = (sessions.state.value as? SessionState.SignedIn)?.user ?: throw ErrorExcept(AuthError.SessionExpired)
        emit(store.save(input.challenge, user.email, input.password).getOrThrow())
    }

    override suspend fun onSucceedDataHandling(intermediate: Unit) =
        UseCaseOutputWithStatus.Success(intermediate)
}
