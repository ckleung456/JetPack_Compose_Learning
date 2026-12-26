package com.example.push.hms

import com.example.push.PushMessageDispatcher
import com.example.push.PushTokenRepository
import com.example.push.PushType
import com.huawei.hms.push.HmsMessageService
import com.huawei.hms.push.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** Receives HMS Push Kit tokens and data messages, on an HMS worker thread. */
@AndroidEntryPoint
class AppHmsMessageService : HmsMessageService() {

    @Inject
    lateinit var dispatcher: PushMessageDispatcher
    @Inject
    lateinit var tokens: PushTokenRepository

    override fun onNewToken(token: String?) {
        if (!token.isNullOrBlank()) tokens.onNewToken(PushType.HMS, token)
    }

    override fun onMessageReceived(message: RemoteMessage?) {
        val data = message?.dataOfMap ?: return
        dispatcher.dispatchBlocking(data)
    }
}
