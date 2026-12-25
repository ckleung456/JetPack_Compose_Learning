package com.example.feature.chat.ui.fab

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.feature.chat.model.domain.tests.ChatTestTags
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatFabUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `shows the unread count`() {
        compose.setContent { MaterialTheme { ChatFabContent(unreadCount = 3, onClick = {}) } }
        compose.onNodeWithTag(ChatTestTags.FAB_BADGE, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `caps the count at 99+`() {
        compose.setContent { MaterialTheme { ChatFabContent(unreadCount = 150, onClick = {}) } }
        compose.onNodeWithText("99+", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `hides the badge when everything is read`() {
        compose.setContent { MaterialTheme { ChatFabContent(unreadCount = 0, onClick = {}) } }
        compose.onNodeWithTag(ChatTestTags.FAB_BADGE, useUnmergedTree = true).assertDoesNotExist()
    }
}
