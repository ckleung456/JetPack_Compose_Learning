package com.example.feature.chat.ui.room

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.feature.chat.model.domain.ChatMessageUi
import com.example.feature.chat.model.domain.MessageStatus
import com.example.feature.chat.model.domain.chatroom.ChatRoomAction
import com.example.feature.chat.model.domain.chatroom.ChatRoomState
import com.example.feature.chat.model.domain.tests.ChatTestTags
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatRoomScreenUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<ChatRoomAction>()

    private fun show(
        vararg messages: ChatMessageUi,
        loadingOlder: Boolean = false,
        isOnline: Boolean = true,
        isInsecure: Boolean = false,
    ) = compose.setContent {
        MaterialTheme {
            ChatRoomScreen(
                state = ChatRoomState(
                    roomName = "Hiking",
                    isOnline = isOnline,
                    isInsecure = isInsecure,
                    messages = persistentListOf(*messages),
                    loadingOlder = loadingOlder,
                ),
                onAction = { actions += it },
            )
        }
    }

    private fun ui(id: String, mine: Boolean, status: MessageStatus = MessageStatus.SENT) =
        ChatMessageUi(id, "message $id", if (mine) "Me" else "Alex", mine, status, "10:00", showSender = !mine)

    @Test
    fun `my messages sit on the right and others' on the left`() {
        show(ui("mine", mine = true), ui("theirs", mine = false))
        val root = compose.onRoot().getBoundsInRoot()
        val mine = compose.onNodeWithTag(ChatTestTags.message("mine")).getBoundsInRoot()
        val theirs = compose.onNodeWithTag(ChatTestTags.message("theirs")).getBoundsInRoot()

        assertTrue("mine should end near the right edge", root.right - mine.right < 32.dp)
        assertTrue("theirs should start near the left edge", theirs.left - root.left < 32.dp)
    }

    @Test
    fun `only failed messages have a resend button, and it resends that message`() {
        show(ui("failed", mine = true, status = MessageStatus.FAILED), ui("ok", mine = true))

        compose.onNodeWithTag(ChatTestTags.resend("ok")).assertDoesNotExist()
        compose.onNodeWithTag(ChatTestTags.resend("failed")).assertIsDisplayed().performClick()
        assertEquals(listOf(ChatRoomAction.OnResend("failed")), actions.filterIsInstance<ChatRoomAction.OnResend>())
    }

    @Test
    fun `asks for older messages when the oldest one is on screen`() {
        show(ui("m2", mine = false), ui("m1", mine = false))
        compose.waitForIdle()
        assertTrue(ChatRoomAction.OnReachedOldest in actions)
    }

    @Test
    fun `shows a loading row above the oldest message only while older ones load`() {
        show(ui("m2", mine = false), ui("m1", mine = false), loadingOlder = true)
        val loading = compose.onNodeWithTag(ChatTestTags.LOADING_OLDER).assertIsDisplayed().getBoundsInRoot()
        assertTrue(loading.bottom <= compose.onNodeWithTag(ChatTestTags.message("m1")).getBoundsInRoot().top)
    }

    @Test
    fun `no loading row otherwise`() {
        show(ui("m1", mine = false))
        compose.onNodeWithTag(ChatTestTags.LOADING_OLDER).assertDoesNotExist()
    }

    @Test
    fun `online shows no banner`() {
        show(ui("m1", mine = false))
        compose.onNodeWithTag(ChatTestTags.OFFLINE_BANNER).assertDoesNotExist()
    }

    @Test
    fun `offline shows the banner in the room too`() {
        show(ui("m1", mine = false), isOnline = false)
        compose.onNodeWithTag(ChatTestTags.OFFLINE_BANNER).assertIsDisplayed()
        compose.onNodeWithText("Offline", substring = true).assertIsDisplayed()
    }

    @Test
    fun `a server that can't be verified says so in the room`() {
        show(ui("m1", mine = false), isOnline = false, isInsecure = true)
        compose.onNodeWithText("Can't verify the chat server's certificate", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Offline", substring = true).assertDoesNotExist()
    }
}
