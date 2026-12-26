package com.example.push.jpush

import android.content.Context
import cn.jpush.android.api.CustomMessage
import cn.jpush.android.api.NotificationMessage
import cn.jpush.android.service.JPushMessageReceiver
import com.example.push.PushMessageDispatcher
import com.example.push.PushTokenRepository
import com.example.push.PushType
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * JPush's callbacks, in the app's main process.
 *
 * - Registration ids go to [PushTokenRepository].
 * - Notifications are shown by JPush or by the phone's own push service. When the app is running, JPush also reports
 *   them here, and the payload is passed on marked as already shown, so features store it without notifying twice.
 *   When the app isn't running, nothing arrives here; the tap opens the app (the server sets the intent) and the
 *   chat catches up from the server.
 * - Custom messages (not used by the chat server) are passed on as normal data pushes.
 *
 * `onReceive` is final in [JPushMessageReceiver], so Hilt can't inject this class; it uses an entry point instead.
 */
class AppJPushReceiver : JPushMessageReceiver() {
    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun dispatcher(): PushMessageDispatcher
        fun tokens(): PushTokenRepository
    }

    private fun dependencies(context: Context) =
        EntryPointAccessors.fromApplication(context.applicationContext, Dependencies::class.java)

    override fun onRegister(context: Context, registrationId: String?) {
        if (!registrationId.isNullOrBlank()) dependencies(context).tokens()
            .onNewToken(PushType.JPUSH, registrationId)
    }

    override fun onNotifyMessageArrived(context: Context, message: NotificationMessage) {
        dispatch(
            context,
            JPushPayloads.toData(message.notificationExtras, notificationShown = true)
        )
    }

    override fun onMessage(context: Context, message: CustomMessage) {
        dispatch(context, JPushPayloads.toData(message.extra, notificationShown = false))
    }

    /** These callbacks run on the main thread, so the handlers (database writes) run on a background scope. */
    private fun dispatch(context: Context, data: Map<String, String>) {
        if (data.isEmpty()) return
        val dispatcher = dependencies(context).dispatcher()
        scope.launch { dispatcher.dispatch(data) }
    }
}
