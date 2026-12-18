package com.example.feature.chat.model.domain.chatroom

import com.example.presentation.model.UiText

sealed interface ChatRoomEvent {
    data object NavigateBack : ChatRoomEvent
    data class ShowMessage(val message: UiText) : ChatRoomEvent
}