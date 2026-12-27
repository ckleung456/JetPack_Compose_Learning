package com.example.feature.chat.model.domain.chatroom

import androidx.compose.runtime.Immutable
import com.example.feature.chat.model.domain.ChatMessageUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

@Immutable
data class ChatRoomState(
    val roomName: String = "",
    val messages: ImmutableList<ChatMessageUi> = persistentListOf(),
    val input: String = "",
    val isOnline: Boolean = false,
    val isInsecure: Boolean = false, // Offline because the server couldn't be verified (pinning or certificate check failed).
    val loadingOlder: Boolean = false,
) {
    val canSend: Boolean get() = input.isNotBlank()
}
