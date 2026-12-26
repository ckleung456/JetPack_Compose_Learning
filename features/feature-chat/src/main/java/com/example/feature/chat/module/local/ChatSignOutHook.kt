package com.example.feature.chat.module.local

import com.example.feature.chat.module.sync.PendingRoomsScheduler
import com.example.auth.session.SignOutHook
import com.example.feature.chat.module.network.ChatSocket
import com.example.feature.chat.module.push.ChatNotifier
import javax.inject.Inject

/**
 * On sign out: close the socket and delete this device's rooms and messages, so the next account signed in here
 * starts with an empty chat instead of seeing the previous user's conversations.
 */
class ChatSignOutHook @Inject constructor(
    private val dao: ChatDao,
    private val socket: ChatSocket,
    private val notifier: ChatNotifier,
    private val pendingRooms: PendingRoomsScheduler,
) : SignOutHook {
    override suspend fun onSignedOut() {
        // Its rooms are about to go, and its calls would act for the account that just left.
        pendingRooms.cancel()
        socket.disconnect()
        notifier.cancelAll()
        dao.clearAll()
    }
}
