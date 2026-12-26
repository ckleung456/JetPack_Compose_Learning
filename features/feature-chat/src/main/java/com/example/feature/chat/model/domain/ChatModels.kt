package com.example.feature.chat.model.domain

/** A room this device has joined. */
data class ChatRoom(
    val roomId: String,
    val roomName: String,
    val lastMessagePreview: String?,
    /** When the room last had a message, or when it was joined if it has none. Rooms sort by this. */
    val activityAt: Long,
    val unreadCount: Int,
    /** A join or leave the server hasn't confirmed yet; the user can retry it. Null once the server has it. */
    val pending: RoomPending? = null,
    /** A join or leave of this room is on its way to the server (from the user, or retried on reconnect). */
    val isUpdating: Boolean = false,
)

/**
 * A change to a room's membership that this device made but the server hasn't confirmed: the request couldn't be
 * sent (offline), timed out or failed. The room stays on the device in this state until the user retries.
 */
enum class RoomPending {
    /** On the device, but not yet joined on the server: no messages come in, and sending is refused. */
    JOIN,

    /** Still a member on the server: messages still come in, but without notifications. */
    LEAVE,
}

/** How one background (REST) attempt at a pending join or leave went, and so what the retry job does next. */
enum class BackgroundRoomOutcome {
    /** The server has it; the room is no longer pending. */
    DONE,

    /** Not now (no network, a timeout, a busy or failing server): try again later. */
    RETRY_LATER,

    /** The server refused the access token (401): stop if that ended the session, else try again later. */
    UNAUTHORIZED,

    /** The server has no REST route for it (older than these routes): stop; the socket finishes it. */
    UNSUPPORTED,

    /** The server refused this request; the room stays pending for the socket or the user's Retry. */
    REFUSED,
}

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

/** Who "I" am in chat: the signed-in account (server mode), or this install's own identity (no server). */
data class ChatProfile(
    /** The account id, or this install's random id; identifies "my" messages. */
    val userId: String,
    /** Shown to others with each message; chosen at registration (or on first use without a server). */
    val displayName: String,
)

/** Where the chat identity stands. */
sealed interface ChatIdentity {
    /** Server mode with no one signed in (the app is on the sign-in screen). */
    data object Unavailable : ChatIdentity

    /** No server, and no name chosen yet: chat asks for one before anything else. */
    data object NeedsName : ChatIdentity

    /** [isAccount]: the signed-in account, which can sign out; otherwise the local identity. */
    data class Ready(val profile: ChatProfile, val isAccount: Boolean) : ChatIdentity
}

/** What the room list shows about "me". Built by `ObserveChatAccountUseCase`. */
data class ChatAccount(
    val displayName: String,
    /** Ask for a name, and don't let chat be used before. */
    val needsName: Boolean,
    /** Offer "Sign out" and "Sign out of all devices". */
    val canSignOut: Boolean,
)

enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED }
