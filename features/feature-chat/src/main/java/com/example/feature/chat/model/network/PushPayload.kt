package com.example.feature.chat.model.network

/**
 * The data-only push the relay server sends for a chat message while the app has no connection. Keys match
 * [ServerFrame.Msg]; FCM and HMS both deliver it as a string map.
 */
data class ChatPushPayload(
    val id: String,
    val roomId: String,
    val roomName: String,
    val senderId: String,
    val senderName: String,
    val text: String,
    val sentAt: Long,
    /** Absent from servers before protocol v2. */
    val seq: Long? = null,
    /** The user has the app open on another device: store the message, but don't notify. */
    val silent: Boolean = false,
) {
    fun toFrame() = ServerFrame.Msg(id, roomId, roomName, senderId, senderName, text, sentAt, seq)

    companion object {
        const val TYPE = "chat_msg"

        fun isChatPush(data: Map<String, String>) = data["type"] == TYPE

        /** Returns null for a payload with missing or malformed fields. */
        fun from(data: Map<String, String>): ChatPushPayload? {
            if (!isChatPush(data)) return null
            return ChatPushPayload(
                id = data["id"] ?: return null,
                roomId = data["roomId"] ?: return null,
                roomName = data["roomName"] ?: return null,
                senderId = data["senderId"] ?: return null,
                senderName = data["senderName"].orEmpty(),
                text = data["text"] ?: return null,
                sentAt = data["sentAt"]?.toLongOrNull() ?: return null,
                seq = data["seq"]?.toLongOrNull(),
                silent = data["silent"] == "1",
            )
        }
    }
}
