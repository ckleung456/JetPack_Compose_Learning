package com.example.feature.chat.model.domain.chats

import androidx.compose.runtime.Immutable
import com.example.feature.chat.model.domain.RoomSummary
import com.example.presentation.model.UiText

@Immutable
sealed interface ChatRoomsDialog {
    /** [isRequired]: shown before first use; dismissing it leaves the chat. */
    data class EditName(val input: String, val isRequired: Boolean) : ChatRoomsDialog

    data class CreateRoom(val input: String, val isSubmitting: Boolean = false, val error: UiText? = null) :
        ChatRoomsDialog

    /** The name to create is taken: offer to join that room instead. */
    data class RoomExists(val room: RoomSummary) : ChatRoomsDialog

    data class ConfirmDelete(val roomId: String, val roomName: String) : ChatRoomsDialog
}