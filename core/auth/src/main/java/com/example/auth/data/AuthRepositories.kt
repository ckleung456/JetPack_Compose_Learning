package com.example.auth.data

import com.example.auth.model.AuthError
import com.example.auth.model.AuthGrant
import com.example.auth.model.AuthUser
import com.example.auth.model.PushChannel
import com.example.domain.EmptyResult
import com.example.domain.Result

/**
 * Unauthenticated auth endpoints (no bearer token): they create sessions. Implemented by `:feature-auth` over a
 * client without the auth interceptor, so a refresh never recurses into itself.
 */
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

    /** Exchanges the refresh token for a new pair; the old refresh token stops working. */
    suspend fun refresh(refreshToken: String): Result<AuthGrant, AuthError>
}

/** Endpoints for the signed-in account. Calls carry the access token (see [com.example.auth.network.AuthHeaderInterceptor]). */
interface AccountRemoteRepository {
    /** Ends this device's session on the server. */
    suspend fun logout(deviceId: String): EmptyResult<AuthError>

    /** Ends every session of the account, on every device. */
    suspend fun logoutAll(): EmptyResult<AuthError>

    suspend fun updateDisplayName(displayName: String): Result<AuthUser, AuthError>

    /** Where to push for this install. */
    suspend fun registerDevice(deviceId: String, channel: PushChannel, token: String, appVersion: String): EmptyResult<AuthError>
}

/** The persisted session: everything needed to restore it after process death. Encrypted at rest. */
interface SessionLocalRepository {
    suspend fun read(): StoredSession?

    suspend fun write(session: StoredSession)

    suspend fun clear()
}
