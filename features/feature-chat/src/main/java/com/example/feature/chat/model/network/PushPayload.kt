package com.example.feature.chat.model.network

/**
 * The data-only push the relay server sends for a chat message while the app has no connection. Keys match
 * [ServerFrame.Msg]; FCM and HMS both deliver it as a string map.
 *
 * @param silent Whether the user has the app open on another device: store the message, but don't notify.
 */
data class ChatPushPayload(
    val id: String,
    val roomId: String,
    val roomName: String,
    val senderId: String,
    val senderName: String,
    val text: String,
    val sentAt: Long,
    val seq: Long? = null,
    val silent: Boolean = false,
) {
    companion object {
        const val TYPE = "chat_msg"
        private const val TYPE_FIELD = "type"
        private const val ID_FIELD = "id"
        private const val ROOM_ID_FIELD = "roomId"
        private const val ROOM_NAME_FIELD = "roomName"
        private const val SENDER_ID_FIELD = "senderId"
        private const val SENDER_NAME_FIELD = "senderName"
        private const val TEXT_FIELD = "text"
        private const val SENT_AT_FIELD = "sentAt"
        private const val SEQ_FIELD = "seq"
        private const val SILENT_FIELD = "silent"

        fun isChatPush(data: Map<String, String>) = data[TYPE_FIELD] == TYPE

        /** Returns null for a payload with missing or malformed fields. */
        fun from(data: Map<String, String>): ChatPushPayload? {
            if (!isChatPush(data)) return null
            return ChatPushPayload(
                id = data[ID_FIELD] ?: return null,
                roomId = data[ROOM_ID_FIELD] ?: return null,
                roomName = data[ROOM_NAME_FIELD] ?: return null,
                senderId = data[SENDER_ID_FIELD] ?: return null,
                senderName = data[SENDER_NAME_FIELD].orEmpty(),
                text = data[TEXT_FIELD] ?: return null,
                sentAt = data[SENT_AT_FIELD]?.toLongOrNull() ?: return null,
                seq = data[SEQ_FIELD]?.toLongOrNull(),
                silent = data[SILENT_FIELD] == "1",
            )
        }
    }

    fun toFrame() = ServerFrame.Msg(id, roomId, roomName, senderId, senderName, text, sentAt, seq)
}
