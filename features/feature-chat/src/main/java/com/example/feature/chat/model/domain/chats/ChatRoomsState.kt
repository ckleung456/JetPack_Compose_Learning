package com.example.feature.chat.model.domain.chats

import androidx.compose.runtime.Immutable
import com.example.feature.chat.model.domain.ChatRoomUi
import com.example.feature.chat.ui.rooms.ChatRoomsDialog
import com.example.feature.chat.ui.rooms.RoomSearchState
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

@Immutable
data class ChatRoomsState(
    val rooms: ImmutableList<ChatRoomUi> = persistentListOf(),
    val isLoaded: Boolean = false,
    val isOnline: Boolean = false,
    val displayName: String? = null,
    val dialog: ChatRoomsDialog? = null,
    val menuRoomId: String? = null,
    val search: RoomSearchState = RoomSearchState(),
)