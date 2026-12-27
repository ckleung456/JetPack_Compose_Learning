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
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL

/**
 * The first-launch question and the no-server mode, on the real app. Needs no relay server; the unreachable-server
 * test is skipped when one answers at the debug build's address.
 */
@RunWith(AndroidJUnit4::class)
class ServerModeGateTest {

    @get:Rule(order = 0)
    val mode = ServerModeRule(AppMode.UNSET)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun waitFor(matcher: SemanticsMatcher, timeoutMillis: Long = 10_000) = composeRule.waitUntil(timeoutMillis) {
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

    @Test
    fun answeringYesWithNoServerOffersRetryThenContinueWithout() {
        assumeFalse("a relay server answers at ${BuildConfig.SERVER_API_BASE_URL}", serverAnswers())
        waitFor(hasTestTag(ServerModeTestTags.YES))
        composeRule.onNode(hasTestTag(ServerModeTestTags.YES)).performClick()

        // The check gives up after 4 s; Retry runs it again and lands on the same choice.
        waitFor(hasTestTag(ServerModeTestTags.RETRY), timeoutMillis = 15_000)
        composeRule.onNode(hasText(BuildConfig.SERVER_API_BASE_URL, substring = true)).assertExists()
        composeRule.onNode(hasTestTag(ServerModeTestTags.RETRY)).performClick()
        waitFor(hasTestTag(ServerModeTestTags.CONTINUE_WITHOUT), timeoutMillis = 15_000)
        composeRule.onNode(hasTestTag(ServerModeTestTags.CONTINUE_WITHOUT)).performClick()

        waitFor(hasText("Countries") and isSelectable())
        composeRule.onNode(hasTestTag(AuthTestTags.LOGIN_SCREEN)).assertDoesNotExist()
        composeRule.onNode(hasTestTag(ServerModeTestTags.DIALOG)).assertDoesNotExist()
    }

    private fun serverAnswers(): Boolean = runCatching {
        val connection = URL("${BuildConfig.SERVER_API_BASE_URL}healthz").openConnection() as HttpURLConnection
        connection.connectTimeout = 2_000
        connection.readTimeout = 2_000
        try { connection.responseCode in 200..299 } finally { connection.disconnect() }
    }.getOrDefault(false)
}
