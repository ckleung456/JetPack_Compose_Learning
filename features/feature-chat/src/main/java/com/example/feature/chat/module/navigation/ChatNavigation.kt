package com.example.feature.chat.module.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.example.feature.chat.api.ChatRoute
import com.example.feature.chat.model.domain.tests.ChatTestTags
import com.example.feature.chat.ui.room.ChatRoomRoot
import com.example.feature.chat.ui.room.ChatRoomViewModel
import com.example.feature.chat.ui.rooms.ChatRoomsRoot
import com.example.presentation.navigation.module.Navigator

/** Chat screens are pushed on top of whichever tab is showing; they are not a tab of their own. */
@Composable
fun EntryProviderScope<NavKey>.ChatNavEntries(navigator: Navigator) {
    entry<ChatRoute.Rooms> {
        ChatRoomsRoot(
            onBack = { navigator.goBack() },
            onOpenRoom = { roomId -> navigator.navigate(ChatRoute.Room(roomId)) },
        )
    }
    entry<ChatRoute.Room> { route ->
        ChatRoomRoot(
            onBack = { navigator.goBack() },
            viewModel = hiltViewModel<ChatRoomViewModel, ChatRoomViewModel.Factory> { factory ->
                factory.create(roomId = route.roomId)
            },
            modifier = Modifier.testTag(ChatTestTags.roomScreen(route.roomId)),
        )
    }
}

fun chatScreensList() = listOf(
    ChatRoute.Rooms::class,
    ChatRoute.Room::class,
)
