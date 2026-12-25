package com.example.auth.session

import com.example.auth.biometric.BiometricCredentialStore
import com.example.auth.data.AccountRemoteRepository
import com.example.auth.data.DeviceIdRepository
import com.example.auth.model.AuthError
import com.example.auth.model.AuthUser
import com.example.domain.EmptyResult
import com.example.domain.Result
import javax.inject.Inject
import javax.inject.Singleton

/** Account actions that touch both the server and the local session. */
@Singleton
class AccountService @Inject constructor(
    private val sessions: SessionManager,
    private val account: AccountRemoteRepository,
    private val deviceIds: DeviceIdRepository,
    private val biometrics: BiometricCredentialStore,
) : AccountActions {
    /**
     * Signs out. For this device only, the local session always ends, even offline: the server session then simply
     * expires. For [everywhere], the server must confirm first, otherwise the other devices would stay signed in while
     * the user believes they are not; the error is returned and nothing changes locally.
     */
    override suspend fun signOut(everywhere: Boolean): EmptyResult<AuthError> {
        if (everywhere) {
            val result = account.logoutAll()
            if (result is Result.Error && result.error != AuthError.SessionExpired) return result
            // "Everywhere" usually means a lost or shared device: fingerprint sign-in must not bring the account back.
            biometrics.clear()
        } else {
            account.logout(deviceIds.deviceId()) // best effort
        }
        sessions.signOutLocally()
        return Result.Success(Unit)
    }

    override suspend fun updateDisplayName(displayName: String): Result<AuthUser, AuthError> {
        val result = account.updateDisplayName(displayName)
        if (result is Result.Success) sessions.onUserUpdated(result.data)
        return result
    }
}
