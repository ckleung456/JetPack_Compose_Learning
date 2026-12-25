package com.example.auth.data

import com.example.auth.model.AuthGrant
import com.example.auth.model.AuthUser
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.Serializable

/** The session as it is written to disk (encrypted, see [EncryptedSessionLocalRepository]). */
@OptIn(InternalSerializationApi::class)
@Serializable
data class StoredSession(
    val userId: String,
    val email: String,
    val displayName: String,
    val accessToken: String,
    val accessExpiresAt: Long,
    val refreshToken: String,
    val refreshExpiresAt: Long,
    val yelpApiKey: String? = null,
)

@OptIn(InternalSerializationApi::class)
fun AuthGrant.toStoredSession() = StoredSession(
    userId = user.id,
    email = user.email,
    displayName = user.displayName,
    accessToken = accessToken,
    accessExpiresAt = accessExpiresAt,
    refreshToken = refreshToken,
    refreshExpiresAt = refreshExpiresAt,
    yelpApiKey = yelpApiKey,
)

@OptIn(InternalSerializationApi::class)
fun StoredSession.toUser() = AuthUser(id = userId, email = email, displayName = displayName)
