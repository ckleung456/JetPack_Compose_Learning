package com.example.feature.chat.model.domain.chats

import androidx.compose.runtime.Immutable
import com.example.feature.chat.model.domain.ChatRoomUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf

@Immutable
data class ChatRoomsState(
    val rooms: ImmutableList<ChatRoomUi> = persistentListOf(),
    val isLoaded: Boolean = false,
    val isOnline: Boolean = false,
    val isInsecure: Boolean = false, // Offline because the server couldn't be verified (pinning or certificate check failed).
    val displayName: String = "",
    val canSignOut: Boolean = false, // Sign-out items in the account menu: only for an account (server mode).
    val isAccountMenuOpen: Boolean = false,
    val dialog: ChatRoomsDialog? = null,
    val menuRoomId: String? = null,
    val search: RoomSearchState = RoomSearchState(),
    val busyRoomIds: ImmutableSet<String> = persistentSetOf(), // Rooms with a join, leave or retry on its way to the server: their rows show progress and ignore taps.
)