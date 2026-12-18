package com.example.feature.chat.model.domain

/** A room this device has joined. */
data class ChatRoom(
    val roomId: String,
    val roomName: String,
    val lastMessagePreview: String?,
    /** When the room last had a message, or when it was joined if it has none. Rooms sort by this. */
    val activityAt: Long,
    val unreadCount: Int,
)

/** A room found by search, which may or may not be joined yet. */
data class RoomSummary(
    val roomId: String,
    val roomName: String,
)

data class ChatMessage(
    val id: String,
    val roomId: String,
    val senderId: String,
    val senderName: String,
    val text: String,
    val sentAt: Long,
    val isMine: Boolean,
    val status: MessageStatus,
)

enum class MessageStatus {
    /** Handed to the socket; waiting for the server's ack. */
    SENDING,

    /** Acked by the server (or received from someone else). */
    SENT,

    /** Not acked in time, or the socket was down. Kept locally so the user can resend it. */
    FAILED,
}

data class ChatProfile(
    /** Stable random id for this install; identifies "my" messages. */
    val userId: String,
    /** Shown to others with each message. Null until the user sets one. */
    val displayName: String?,
)

enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED }
