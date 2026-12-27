package com.example.feature.chat.model.domain

import androidx.compose.runtime.Immutable
import com.example.domain.Error
import com.example.auth.model.AuthError
import com.example.feature.chat.R
import com.example.presentation.model.UiText
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

@Immutable
data class ChatRoomUi(
    val roomId: String,
    val roomName: String,
    val preview: String?,
    val timeLabel: String,
    val unreadCount: Int,
    val pending: RoomPending? = null, // A join or leave the server hasn't confirmed: the row says so and offers Retry.
    val isUpdating: Boolean = false, // A join or leave is on its way to the server: the row shows progress instead of Retry.
)

@Immutable
data class RoomResultUi(
    val roomId: String,
    val roomName: String,
    val isJoined: Boolean,
)

/**
 * Rooms found by a search. When the server can't be reached, [results] are the matching rooms this device has joined
 * and [error] says why the rest are missing.
 */
@Immutable
data class RoomSearchResultUi(
    val results: ImmutableList<RoomResultUi> = persistentListOf(),
    val error: UiText? = null,
)

@Immutable
data class ChatMessageUi(
    val id: String,
    val text: String,
    val senderName: String,
    val isMine: Boolean,
    val status: MessageStatus,
    val timeLabel: String,
    val showSender: Boolean,
    /** Show "Deleted user" with the sender's name. */
    val senderDeleted: Boolean = false,
)

fun ChatRoom.toUi(now: Long) = ChatRoomUi(
    roomId = roomId,
    roomName = roomName,
    preview = lastMessagePreview,
    timeLabel = formatTime(activityAt, now),
    unreadCount = unreadCount,
    pending = pending,
    isUpdating = isUpdating,
)

fun RoomSummary.toUi(joinedIds: Set<String>) =
    RoomResultUi(roomId, roomName, isJoined = roomId in joinedIds)

fun List<ChatMessage>.toUi(now: Long): List<ChatMessageUi> = mapIndexed { index, message ->
    // The next item is the previous message in time.
    val previous = getOrNull(index + 1)
    ChatMessageUi(
        id = message.id,
        text = message.text,
        senderName = message.senderName,
        isMine = message.isMine,
        status = message.status,
        timeLabel = formatTime(message.sentAt, now),
        showSender = !message.isMine && (previous == null || previous.senderId != message.senderId),
        senderDeleted = message.senderDeleted,
    )
}

/** Time of day for today, the date otherwise. */
fun formatTime(at: Long, now: Long): String {
    val day = Calendar.getInstance().apply { timeInMillis = at }
    val today = Calendar.getInstance().apply { timeInMillis = now }
    val sameDay = day.get(Calendar.YEAR) == today.get(Calendar.YEAR) &&
            day.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
    val format =
        if (sameDay) DateFormat.getTimeInstance(DateFormat.SHORT) else DateFormat.getDateInstance(
            DateFormat.SHORT
        )
    return format.format(Date(at))
}

fun ChatError.toUiText(): UiText = when (this) {
    ChatError.NotConnected -> UiText.StringResource(R.string.chat_error_offline)
    ChatError.Timeout -> UiText.StringResource(R.string.chat_error_timeout)
    ChatError.InvalidName -> UiText.StringResource(R.string.chat_error_invalid_room_name)
    is ChatError.NameTaken -> UiText.StringResource(
        R.string.chat_room_exists_message,
        room.roomName
    )

    is ChatError.Rejected -> UiText.StringResource(R.string.chat_error_generic)
    ChatError.InvalidDisplayName -> UiText.StringResource(R.string.chat_error_invalid_name)
    ChatError.RoomNotFound -> UiText.StringResource(R.string.chat_room_not_found)
    ChatError.NotJoined -> UiText.StringResource(R.string.chat_error_not_joined)
    is ChatError.TooManyNewRooms -> UiText.StringResource(R.string.chat_error_too_many_new_rooms)
    ChatError.TooManyRooms -> UiText.StringResource(R.string.chat_error_too_many_rooms)
}

/**
 * Why a join or leave of [roomName] didn't finish. When the server couldn't be reached or refused, the room is kept
 * pending, and the message says it can be retried.
 */
fun Error.toRoomChangeUiText(roomName: String, isJoin: Boolean): UiText = when (this) {
    ChatError.NotConnected, ChatError.Timeout, is ChatError.Rejected -> UiText.StringResource(
        if (isJoin) R.string.chat_join_pending_message else R.string.chat_leave_pending_message,
        roomName,
    )

    else -> toChatUiText()
}

/** For a use case's `Failed.error`: chat errors get their own message, anything unexpected a generic one. */
fun Error.toChatUiText(): UiText = when (this) {
    is ChatError -> toUiText()
    // Account calls (rename, sign out) made from chat.
    AuthError.Network -> UiText.StringResource(R.string.chat_error_offline)
    AuthError.InsecureConnection -> UiText.StringResource(R.string.chat_error_insecure)
    is AuthError.RateLimited -> UiText.StringResource(R.string.chat_error_rate_limited)
    is AuthError.Validation -> UiText.StringResource(R.string.chat_error_invalid_name)
    else -> UiText.StringResource(R.string.chat_error_generic)
}
