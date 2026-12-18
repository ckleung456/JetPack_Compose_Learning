package com.example.feature.chat.model.domain.chats

import androidx.compose.runtime.Immutable
import com.example.feature.chat.model.domain.RoomResultUi
import com.example.presentation.model.UiText
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

@Immutable
data class RoomSearchState(
    val isActive: Boolean = false,
    val query: String = "",
    val isSearching: Boolean = false,
    val results: ImmutableList<RoomResultUi> = persistentListOf(),
    val error: UiText? = null,
)
