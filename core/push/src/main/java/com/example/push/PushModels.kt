package com.example.push

enum class PushType(val wireName: String) {
    FCM("fcm"),
    HMS("hms"),

    /** JPush (Aurora Mobile), routing to Xiaomi, OPPO, vivo, Honor and Meizu's own push channels in mainland China. */
    JPUSH("jpush"),
}

data class PushToken(val type: PushType, val token: String)

data class PushConfig(
    val firebaseApplicationId: String,
    val firebaseApiKey: String,
    val firebaseProjectId: String,
    val firebaseSenderId: String,
    val hmsAppId: String,
    val jpushAppKey: String = "", // The JPush AppKey. The SDK reads it from the manifest; it's here so the app knows whether JPush is set up.
) {
    val isFcmConfigured: Boolean
        get() = listOf(
            firebaseApplicationId,
            firebaseApiKey,
            firebaseProjectId,
            firebaseSenderId
        ).none { it.isBlank() }

    val isHmsConfigured: Boolean get() = hmsAppId.isNotBlank()

    val isJPushConfigured: Boolean get() = jpushAppKey.isNotBlank()
}
