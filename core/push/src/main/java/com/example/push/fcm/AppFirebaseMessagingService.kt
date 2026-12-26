package com.example.push.fcm

import com.example.push.PushMessageDispatcher
import com.example.push.PushTokenRepository
import com.example.push.PushType
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** Receives FCM tokens and data messages. Both callbacks run on a Firebase worker thread. */
@AndroidEntryPoint
class AppFirebaseMessagingService : FirebaseMessagingService() {

    @Inject
    lateinit var dispatcher: PushMessageDispatcher
    @Inject
    lateinit var tokens: PushTokenRepository

    override fun onNewToken(token: String) {
        tokens.onNewToken(PushType.FCM, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        dispatcher.dispatchBlocking(message.data)
    }
}
