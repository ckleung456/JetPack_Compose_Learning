package com.example.feature.auth.usecase

import com.example.auth.biometric.BiometricChallenge
import com.example.auth.biometric.BiometricCredentialStore
import com.example.auth.data.AuthRemoteRepository
import com.example.auth.data.DeviceIdRepository
import com.example.auth.model.AuthError
import com.example.auth.model.AuthGrant
import com.example.auth.model.AuthUser
import com.example.auth.session.SessionManager
import com.example.domain.Result
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.shared.lib.FlowUseCase
import com.example.shared.lib.getOrThrow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * Signs in with the saved password, after the prompt unlocked [BiometricChallenge]. A password the server no longer
 * accepts (changed elsewhere) deletes the saved one, so the next attempt asks for the password.
 */
class BiometricSignInUseCase @Inject constructor(
    private val store: BiometricCredentialStore,
    private val remote: AuthRemoteRepository,
    private val deviceIds: DeviceIdRepository,
    private val sessions: SessionManager,
) : FlowUseCase<BiometricChallenge, AuthGrant, AuthUser>() {

    override suspend fun flowWork(input: BiometricChallenge): Flow<AuthGrant> = flow {
        val credentials = store.read(challenge = input).getOrThrow()
        val result = remote.login(
            email = credentials.email,
            password = credentials.password,
            deviceId = deviceIds.deviceId()
        )
        if (result is Result.Error && result.error == AuthError.InvalidCredentials) store.clear()
        val grant = result.getOrThrow()
        sessions.onSignedIn(grant = grant)
        emit(grant)
    }

    override suspend fun onSucceedDataHandling(intermediate: AuthGrant) =
        UseCaseOutputWithStatus.Success(intermediate.user)
}
