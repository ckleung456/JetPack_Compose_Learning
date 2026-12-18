package com.example.feature.chat.module.push

import com.example.feature.chat.model.network.ChatPushPayload
import com.example.feature.chat.module.domain.ChatRepository
import com.example.push.PushMessageHandler
import javax.inject.Inject

/**
 * Chat messages that arrive by push (FCM or HMS) while the app has no connection: stored so the unread badge is right
 * when the app opens, and shown as a notification.
 */
class ChatPushHandler @Inject constructor(
    private val repository: ChatRepository,
    private val notifier: ChatNotifier,
) : PushMessageHandler {

    override fun canHandle(data: Map<String, String>) = ChatPushPayload.isChatPush(data)

    override suspend fun handle(data: Map<String, String>) {
        val payload = ChatPushPayload.from(data) ?: return
        val message = repository.onPushMessage(payload) ?: return // duplicate, or a room we've left
        if (!message.isMine) notifier.showMessage(payload.roomName, message)
    }
}
