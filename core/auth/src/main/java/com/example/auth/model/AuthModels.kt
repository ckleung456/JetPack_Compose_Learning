package com.example.auth.model

data class AuthUser(
    val id: String,
    val email: String,
    val displayName: String, // The name others see in chat, chosen at registration.
)

data class AuthGrant(
    val user: AuthUser,
    val accessToken: String,
    val accessExpiresAt: Long,
    val refreshToken: String,
    val refreshExpiresAt: Long,
    val yelpApiKey: String?,
)

sealed interface SessionState {
    data object Loading : SessionState
    data object SignedOut : SessionState
    data class SignedIn(val user: AuthUser) : SessionState
}

enum class PushChannel(val wireName: String) {
    FCM("fcm"),
    HMS("hms"),
    JPUSH("jpush")
}
