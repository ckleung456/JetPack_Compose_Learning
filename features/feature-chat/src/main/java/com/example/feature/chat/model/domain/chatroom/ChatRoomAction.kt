package com.example.feature.chat.model.domain.chatroom

sealed interface ChatRoomAction {
    data object OnBackClick : ChatRoomAction
    data class OnInputChange(val text: String) : ChatRoomAction
    data object OnSend : ChatRoomAction
    data class OnResend(val messageId: String) : ChatRoomAction
    data class OnVisibilityChange(val visible: Boolean) : ChatRoomAction
    data object OnReachedOldest : ChatRoomAction
}