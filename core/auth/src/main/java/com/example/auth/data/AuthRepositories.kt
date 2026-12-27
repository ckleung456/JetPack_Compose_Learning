package com.example.auth.data

import com.example.auth.model.AuthError
import com.example.auth.model.AuthGrant
import com.example.auth.model.AuthUser
import com.example.auth.model.PushChannel
import com.example.domain.EmptyResult
import com.example.domain.Result

interface AuthRemoteRepository {
    /**
     * Creates an account. [idempotencyKey] identifies this submission: sent again on a retry (same key), the server
     * answers with the account the first attempt created instead of "email already in use" when only the response was
     * lost. A new submission (different name or email) needs a new key.
     */
    suspend fun register(
        email: String,
        password: String,
        displayName: String,
        deviceId: String,
        idempotencyKey: String? = null,
    ): Result<AuthGrant, AuthError>

    suspend fun login(email: String, password: String, deviceId: String): Result<AuthGrant, AuthError>

    suspend fun refresh(refreshToken: String): Result<AuthGrant, AuthError>
}

interface AccountRemoteRepository {
    suspend fun logout(deviceId: String): EmptyResult<AuthError>

    suspend fun logoutAll(): EmptyResult<AuthError>

    suspend fun updateDisplayName(displayName: String): Result<AuthUser, AuthError>

    suspend fun registerDevice(deviceId: String, channel: PushChannel, token: String, appVersion: String): EmptyResult<AuthError>

    /** New tokens for this device; the server signs every other device out. */
    suspend fun changePassword(currentPassword: String, newPassword: String, deviceId: String): Result<AuthGrant, AuthError>

    suspend fun deleteAccount(password: String): EmptyResult<AuthError>
}

interface SessionLocalRepository {
    suspend fun read(): StoredSession?

    suspend fun write(session: StoredSession)

    suspend fun clear()
}
