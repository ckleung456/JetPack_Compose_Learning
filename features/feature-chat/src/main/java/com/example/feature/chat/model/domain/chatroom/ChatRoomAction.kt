package com.example.feature.chat.model.domain.chatroom

sealed interface ChatRoomAction {
    data object OnBackClick : ChatRoomAction
    data class OnInputChange(val text: String) : ChatRoomAction
    data object OnSend : ChatRoomAction
    data class OnResend(val messageId: String) : ChatRoomAction

    /** The screen became visible (resumed) or hidden; messages are only marked read while visible. */
    data class OnVisibilityChange(val visible: Boolean) : ChatRoomAction

    /** The list is scrolled to its oldest message: load older ones if a long absence left some out. */
    data object OnReachedOldest : ChatRoomAction
}