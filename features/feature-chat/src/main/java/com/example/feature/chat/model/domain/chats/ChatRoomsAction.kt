package com.example.feature.chat.model.domain.chats

import com.example.feature.chat.model.domain.RoomResultUi

sealed interface ChatRoomsAction {
    data object OnBackClick : ChatRoomsAction
    data object OnCreateClick : ChatRoomsAction
    data object OnAccountMenuClick : ChatRoomsAction
    data object OnAccountMenuDismiss : ChatRoomsAction
    data object OnEditNameClick : ChatRoomsAction
    data class OnSignOutClick(val everywhere: Boolean) : ChatRoomsAction
    data class OnDialogInputChange(val text: String) : ChatRoomsAction
    data object OnDialogConfirm : ChatRoomsAction
    data object OnDialogDismiss : ChatRoomsAction
    data class OnRoomClick(val roomId: String) : ChatRoomsAction
    data class OnRoomLongPress(val roomId: String) : ChatRoomsAction
    data object OnMenuDismiss : ChatRoomsAction
    data class OnDeleteClick(val roomId: String) : ChatRoomsAction

    /** Send a room's pending join or leave again. */
    data class OnRetryClick(val roomId: String) : ChatRoomsAction
    data class OnSearchActiveChange(val active: Boolean) : ChatRoomsAction
    data class OnSearchQueryChange(val query: String) : ChatRoomsAction
    data class OnSearchResultClick(val result: RoomResultUi) : ChatRoomsAction
}