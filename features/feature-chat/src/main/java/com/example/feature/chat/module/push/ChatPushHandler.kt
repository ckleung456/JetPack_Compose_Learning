package com.example.feature.chat.module.push

import com.example.feature.chat.model.network.ChatPushPayload
import com.example.feature.chat.module.domain.ChatRepository
import com.example.push.PushMessageHandler
import javax.inject.Inject

/**
 * Chat messages that arrive by push while the app has no connection: stored so the unread badge is right when the app
 * opens, and shown as a notification, unless the push channel already showed one (JPush; see
 * [PushMessageHandler.KEY_NOTIFICATION_SHOWN]) or the push is silent (the user is in the app on another device).
 */
class ChatPushHandler @Inject constructor(
    private val repository: ChatRepository,
    private val notifier: ChatNotifier,
) : PushMessageHandler {

    override fun canHandle(data: Map<String, String>) = ChatPushPayload.isChatPush(data)

    override suspend fun handle(data: Map<String, String>) {
        val payload = ChatPushPayload.from(data) ?: return
        val message = repository.onPushMessage(payload) ?: return // duplicate, or a room we've left
        val alreadyShown = data[PushMessageHandler.KEY_NOTIFICATION_SHOWN] == "true"
        if (!message.isMine && !alreadyShown && !payload.silent) {
            notifier.showMessage(
                payload.roomName,
                message
            )
        }
    }
}
