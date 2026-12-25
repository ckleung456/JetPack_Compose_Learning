package com.example.feature.chat.model.domain.chatroom

import androidx.compose.runtime.Immutable
import com.example.feature.chat.model.domain.ChatMessageUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

@Immutable
data class ChatRoomState(
    val roomName: String = "",
    /** Newest first, for the reversed list. */
    val messages: ImmutableList<ChatMessageUi> = persistentListOf(),
    val input: String = "",
    val isOnline: Boolean = false,
    /** A page of older messages is being fetched from the server. */
    val loadingOlder: Boolean = false,
) {
    val canSend: Boolean get() = input.isNotBlank()
}
