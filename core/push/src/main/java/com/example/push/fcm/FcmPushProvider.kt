package com.example.push.fcm

import android.content.Context
import com.example.push.PushConfig
import com.example.push.PushProvider
import com.example.push.PushType
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/** Firebase Cloud Messaging, for devices with Google Play services. */
@Singleton
class FcmPushProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    private val config: PushConfig,
) : PushProvider {
    override val type = PushType.FCM
    override val priority = 0

    override fun isAvailable(): Boolean =
        config.isFcmConfigured &&
                GoogleApiAvailability.getInstance()
                    .isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS

    override suspend fun fetchToken(): String? {
        ensureFirebase()
        val messaging = FirebaseMessaging.getInstance()
        messaging.isAutoInitEnabled = true
        return messaging.token.await()
    }

    /** Initializes Firebase from [PushConfig] instead of google-services.json, once. */
    private fun ensureFirebase() {
        if (FirebaseApp.getApps(context).isNotEmpty()) return
        val options = FirebaseOptions.Builder()
            .setApplicationId(config.firebaseApplicationId)
            .setApiKey(config.firebaseApiKey)
            .setProjectId(config.firebaseProjectId)
            .setGcmSenderId(config.firebaseSenderId)
            .build()
        FirebaseApp.initializeApp(context, options)
    }
}
