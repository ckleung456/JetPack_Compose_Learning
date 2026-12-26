package com.example.auth.model

internal data class SessionLive(
    val user: AuthUser,
    val accessToken: String,
    val accessExpiresAt: Long,
    val yelpApiKey: String?
)
