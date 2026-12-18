package com.example.feature.chat.model.domain

import androidx.compose.runtime.Immutable
import com.example.feature.chat.R
import com.example.presentation.model.UiText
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
)

@Immutable
data class RoomResultUi(
    val roomId: String,
    val roomName: String,
    val isJoined: Boolean,
)

@Immutable
data class ChatMessageUi(
    val id: String,
    val text: String,
    val senderName: String,
    val isMine: Boolean,
    val status: MessageStatus,
    val timeLabel: String,
    /** Show the sender's name above the bubble: others' messages, at the start of a run from that sender. */
    val showSender: Boolean,
)

fun ChatRoom.toUi(now: Long) = ChatRoomUi(
    roomId = roomId,
    roomName = roomName,
    preview = lastMessagePreview,
    timeLabel = formatTime(activityAt, now),
    unreadCount = unreadCount,
)

fun RoomSummary.toUi(joinedIds: Set<String>) = RoomResultUi(roomId, roomName, isJoined = roomId in joinedIds)

/** [messages] newest first, as stored; the result keeps that order. */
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
    )
}

/** Time of day for today, the date otherwise. */
fun formatTime(at: Long, now: Long): String {
    val day = Calendar.getInstance().apply { timeInMillis = at }
    val today = Calendar.getInstance().apply { timeInMillis = now }
    val sameDay = day.get(Calendar.YEAR) == today.get(Calendar.YEAR) &&
        day.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
    val format = if (sameDay) DateFormat.getTimeInstance(DateFormat.SHORT) else DateFormat.getDateInstance(DateFormat.SHORT)
    return format.format(Date(at))
}

fun ChatError.toUiText(): UiText = when (this) {
    ChatError.NotConnected -> UiText.StringResource(R.string.chat_error_offline)
    ChatError.Timeout -> UiText.StringResource(R.string.chat_error_timeout)
    ChatError.InvalidName -> UiText.StringResource(R.string.chat_error_invalid_room_name)
    is ChatError.NameTaken -> UiText.StringResource(R.string.chat_room_exists_message, room.roomName)
    is ChatError.Rejected -> UiText.StringResource(R.string.chat_error_generic)
}
