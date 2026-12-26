package com.example.feature.chat.model.domain.chats

import androidx.compose.runtime.Immutable
import com.example.feature.chat.model.domain.RoomSummary
import com.example.presentation.model.UiText

@Immutable
sealed interface ChatRoomsDialog {
    /** [isRequired]: first use without the server; chat needs a name, so dismissing leaves chat. */
    data class EditName(
        val input: String,
        val isSubmitting: Boolean = false,
        val isRequired: Boolean = false
    ) :
        ChatRoomsDialog

    /** Sign out of this device, or of every device ([everywhere]). */
    data class ConfirmSignOut(val everywhere: Boolean, val isSubmitting: Boolean = false) :
        ChatRoomsDialog

    data class CreateRoom(
        val input: String,
        val isSubmitting: Boolean = false,
        val error: UiText? = null
    ) :
        ChatRoomsDialog

    /** The name to create is taken: offer to join that room instead. */
    data class RoomExists(val room: RoomSummary) : ChatRoomsDialog

    data class ConfirmDelete(
        val roomId: String,
        val roomName: String,
        val isSubmitting: Boolean = false
    ) : ChatRoomsDialog
}