package com.example.push

enum class PushType(val wireName: String) {
    FCM("fcm"),
    HMS("hms"),
}

data class PushToken(val type: PushType, val token: String)

data class PushConfig(
    val firebaseApplicationId: String,
    val firebaseApiKey: String,
    val firebaseProjectId: String,
    val firebaseSenderId: String,
    val hmsAppId: String,
) {
    val isFcmConfigured: Boolean
        get() = listOf(firebaseApplicationId, firebaseApiKey, firebaseProjectId, firebaseSenderId).none { it.isBlank() }

    val isHmsConfigured: Boolean get() = hmsAppId.isNotBlank()
}
