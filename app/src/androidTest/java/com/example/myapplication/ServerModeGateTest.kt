package com.example.myapplication

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.auth.mode.AppMode
import com.example.feature.auth.model.domain.tests.ServerSettingsTestTags
import com.example.feature.auth.model.domain.tests.AuthTestTags
import com.example.feature.auth.model.domain.tests.ServerModeTestTags
import com.example.feature.settings.ui.SettingsTestTags
import com.example.presentation.ShellTestTags
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The first-launch question and the no-server mode, on the real app. Needs no relay server. */
@RunWith(AndroidJUnit4::class)
class ServerModeGateTest {

    @get:Rule(order = 0)
    val mode = ServerModeRule(AppMode.UNSET)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun waitFor(matcher: SemanticsMatcher) = composeRule.waitUntil(timeoutMillis = 10_000) {
        composeRule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun answeringNoOpensTheAppWithoutSignIn() {
        waitFor(hasTestTag(ServerModeTestTags.DIALOG))
        composeRule.onNode(hasTestTag(ServerModeTestTags.NO)).performClick()

        waitFor(hasText("Countries") and isSelectable())
        composeRule.onNode(hasTestTag(AuthTestTags.LOGIN_SCREEN)).assertDoesNotExist()
    }

    @Test
    fun theSettingsButtonOpensSettingsWithTheServerSection() {
        waitFor(hasTestTag(ServerModeTestTags.NO))
        composeRule.onNode(hasTestTag(ServerModeTestTags.NO)).performClick()
        waitFor(hasTestTag(ShellTestTags.SETTINGS_BUTTON))
        composeRule.onNode(hasTestTag(ShellTestTags.SETTINGS_BUTTON)).performClick()

        waitFor(hasTestTag(SettingsTestTags.SCREEN))
        composeRule.onNode(hasTestTag(SettingsTestTags.section("server"))).assertExists()
        composeRule.onNode(hasTestTag(SettingsTestTags.section("videos"))).assertExists()
        composeRule.onNode(hasTestTag(ServerSettingsTestTags.USE_SERVER)).assertExists()
    }
}
