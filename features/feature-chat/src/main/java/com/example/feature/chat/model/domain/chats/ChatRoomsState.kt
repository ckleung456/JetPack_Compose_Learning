package com.example.feature.chat.model.domain.chats

import androidx.compose.runtime.Immutable
import com.example.feature.chat.model.domain.ChatRoomUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

@Immutable
data class ChatRoomsState(
    val rooms: ImmutableList<ChatRoomUi> = persistentListOf(),
    val isLoaded: Boolean = false,
    val isOnline: Boolean = false,
    val displayName: String = "",
    // Sign-out items in the account menu: only for an account (server mode).
    val canSignOut: Boolean = false,
    val isAccountMenuOpen: Boolean = false,
    val dialog: ChatRoomsDialog? = null,
    val menuRoomId: String? = null,
    val search: RoomSearchState = RoomSearchState(),
)