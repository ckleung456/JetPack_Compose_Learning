package com.example.feature.chat.ui.rooms

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.feature.chat.model.domain.ChatRoomUi
import com.example.feature.chat.model.domain.RoomPending
import com.example.feature.chat.model.domain.chats.ChatRoomsAction
import com.example.feature.chat.model.domain.chats.ChatRoomsDialog
import com.example.feature.chat.model.domain.chats.ChatRoomsState
import com.example.feature.chat.model.domain.tests.ChatTestTags
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatRoomsScreenUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<ChatRoomsAction>()
    private val hiking = ChatRoomUi("hiking", "Hiking", "See you", "10:00", unreadCount = 2)

    private fun show(state: ChatRoomsState) = compose.setContent {
        MaterialTheme { ChatRoomsScreen(state = state, onAction = { actions += it }) }
    }

    @Test
    fun `tapping a room opens it and long-pressing asks for options`() {
        show(ChatRoomsState(rooms = persistentListOf(hiking), isLoaded = true, isOnline = true))

        compose.onNodeWithTag(ChatTestTags.room("hiking")).performClick()
        compose.onNodeWithTag(ChatTestTags.room("hiking")).performTouchInput { longClick() }

        assertTrue(ChatRoomsAction.OnRoomClick("hiking") in actions)
        assertTrue(ChatRoomsAction.OnRoomLongPress("hiking") in actions)
    }

    @Test
    fun `the open menu offers delete`() {
        show(ChatRoomsState(rooms = persistentListOf(hiking), isLoaded = true, isOnline = true, menuRoomId = "hiking"))

        compose.onNodeWithTag(ChatTestTags.DELETE_MENU_ITEM).performClick()
        assertTrue(ChatRoomsAction.OnDeleteClick("hiking") in actions)
    }

    @Test
    fun `delete confirmation confirms through the dialog`() {
        show(
            ChatRoomsState(
                rooms = persistentListOf(hiking),
                isLoaded = true,
                dialog = ChatRoomsDialog.ConfirmDelete("hiking", "Hiking"),
            )
        )
        compose.onNodeWithTag(ChatTestTags.DIALOG_CONFIRM).performClick()
        assertTrue(ChatRoomsAction.OnDialogConfirm in actions)
    }

    @Test
    fun `a pending room says so and offers retry`() {
        val pending = hiking.copy(pending = RoomPending.JOIN)
        show(ChatRoomsState(rooms = persistentListOf(pending), isLoaded = true, isOnline = true))

        compose.onNodeWithTag(ChatTestTags.roomPending("hiking"), useUnmergedTree = true).assertTextEquals("Not joined yet")
        compose.onNodeWithTag(ChatTestTags.roomRetry("hiking")).performClick()
        assertTrue(ChatRoomsAction.OnRetryClick("hiking") in actions)
    }

    @Test
    fun `a room with a request on its way shows progress and ignores taps`() {
        val pending = hiking.copy(pending = RoomPending.LEAVE)
        show(ChatRoomsState(rooms = persistentListOf(pending), isLoaded = true, busyRoomIds = persistentSetOf("hiking")))

        compose.onNodeWithTag(ChatTestTags.roomBusy("hiking"), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(ChatTestTags.roomRetry("hiking")).assertDoesNotExist()
        compose.onNodeWithTag(ChatTestTags.room("hiking")).performClick()
        assertTrue(actions.isEmpty())
    }

    @Test
    fun `a room retried on reconnect shows progress instead of Retry`() {
        show(ChatRoomsState(rooms = persistentListOf(hiking.copy(pending = RoomPending.JOIN, isUpdating = true)), isLoaded = true))

        compose.onNodeWithTag(ChatTestTags.roomBusy("hiking"), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(ChatTestTags.roomRetry("hiking")).assertDoesNotExist()
    }

    @Test
    fun `offline shows a banner`() {
        show(ChatRoomsState(isLoaded = true, isOnline = false))
        compose.onNodeWithTag(ChatTestTags.OFFLINE_BANNER).assertIsDisplayed()
        compose.onNodeWithText("Offline", substring = true).assertIsDisplayed()
    }

    @Test
    fun `a server that can't be verified says so in the banner`() {
        show(ChatRoomsState(isLoaded = true, isOnline = false, isInsecure = true))
        compose.onNodeWithText("Can't verify the chat server's certificate", substring = true).assertIsDisplayed()
    }
}
