package com.example.feature.chat.model.domain.chats

import com.example.presentation.model.UiText

sealed interface ChatRoomsEvent {
    data class NavigateToRoom(val roomId: String) : ChatRoomsEvent
    data object NavigateBack : ChatRoomsEvent
    data class ShowMessage(val message: UiText) : ChatRoomsEvent
}