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

@Singleton
class AccountService @Inject constructor(
    private val sessions: SessionManager,
    private val account: AccountRemoteRepository,
    private val deviceIds: DeviceIdRepository,
    private val biometrics: BiometricCredentialStore,
) : AccountActions, AccountSecurity {

    override suspend fun signOut(everywhere: Boolean): EmptyResult<AuthError> {
        if (everywhere) {
            val result = account.logoutAll()
            if (result is Result.Error && result.error != AuthError.SessionExpired) return result
            // "Everywhere" usually means a lost or shared device: fingerprint sign-in must not bring the account back.
            biometrics.clear()
        } else {
            account.logout(deviceId = deviceIds.deviceId())
        }
        sessions.signOutLocally()
        return Result.Success(Unit)
    }

    override suspend fun changePassword(currentPassword: String, newPassword: String): Result<AuthUser, AuthError> {
        val result = account.changePassword(currentPassword, newPassword, deviceIds.deviceId())
        if (result !is Result.Success) return result as Result.Error
        // The new tokens first: the old ones stopped working on the server.
        sessions.onSignedIn(result.data)
        biometrics.clear()
        return Result.Success(result.data.user)
    }

    override suspend fun deleteAccount(password: String): EmptyResult<AuthError> {
        val result = account.deleteAccount(password)
        if (result is Result.Error) return result
        biometrics.clear()
        sessions.signOutLocally()
        return Result.Success(Unit)
    }

    override suspend fun updateDisplayName(displayName: String): Result<AuthUser, AuthError> {
        val result = account.updateDisplayName(displayName)
        if (result is Result.Success) sessions.onUserUpdated(result.data)
        return result
    }
}
