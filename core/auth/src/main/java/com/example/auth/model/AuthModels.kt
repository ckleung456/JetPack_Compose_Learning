package com.example.auth.model

/** The signed-in account. */
data class AuthUser(
    val id: String,
    val email: String,
    /** The name others see in chat, chosen at registration. */
    val displayName: String,
)

/** What the server hands out on register, login and refresh. Times are milliseconds since epoch. */
data class AuthGrant(
    val user: AuthUser,
    val accessToken: String,
    val accessExpiresAt: Long,
    val refreshToken: String,
    val refreshExpiresAt: Long,
    /** Yelp Fusion key for the Business tab, or null when the server has none (the app's own key is used then). */
    val yelpApiKey: String?,
)

/** Whether someone is signed in. [Loading] only until the stored session has been read after process start. */
sealed interface SessionState {
    data object Loading : SessionState
    data object SignedOut : SessionState
    data class SignedIn(val user: AuthUser) : SessionState
}

/** Push channel of a device registration, as the server names it. */
enum class PushChannel(val wireName: String) { FCM("fcm"), HMS("hms"), JPUSH("jpush") }
