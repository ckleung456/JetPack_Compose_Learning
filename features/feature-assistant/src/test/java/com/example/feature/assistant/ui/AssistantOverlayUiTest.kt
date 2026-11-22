package com.example.feature.assistant.ui

import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.domain.assistant.AppDestination
import com.example.feature.assistant.TestSkill
import com.example.feature.assistant.domain.AssistantActionExecutor
import com.example.feature.assistant.domain.AssistantConfig
import com.example.feature.assistant.domain.AssistantEngine
import com.example.feature.assistant.fakeFeature
import com.example.feature.assistant.nlu.AssistantArgumentValidator
import com.example.feature.assistant.nlu.FtsIntentResolver
import com.example.feature.assistant.nlu.ResolverConfig
import com.example.feature.assistant.testCatalog
import com.example.feature.assistant.ui.components.AssistantTestTags
import com.example.feature.assistant.ui.viewmodel.AssistantViewModel
import com.example.shared.lib.assistant.AssistantCommandBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class AssistantOverlayUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val bus = AssistantCommandBus()
    private val catalog = testCatalog()
    private val engine = AssistantEngine(
        FtsIntentResolver(catalog, ResolverConfig()),
        AssistantActionExecutor(bus, catalog, AssistantArgumentValidator(), AssistantConfig(commandTimeout = 5.seconds)),
        catalog,
        bus,
    )
    private val featureScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = featureScope.cancel()

    private fun setContent(): AssistantViewModel {
        val viewModel = AssistantViewModel(SavedStateHandle(), engine)
        composeRule.setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            AssistantOverlayContent(state = state, onAction = viewModel::onAction)
        }
        return viewModel
    }

    @Test
    fun fab_opensTheChat_andCloseHidesIt() {
        setContent()
        composeRule.onNodeWithTag(AssistantTestTags.PANEL).assertDoesNotExist()

        composeRule.onNodeWithContentDescription("Open assistant").performClick()
        composeRule.onNodeWithTag(AssistantTestTags.PANEL).assertIsDisplayed()
        composeRule.onNodeWithTag(AssistantTestTags.FAB).assertDoesNotExist()
        composeRule.onNodeWithText("Hi! I can open any section", substring = true).assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Close assistant").performClick()
        composeRule.onNodeWithTag(AssistantTestTags.PANEL).assertDoesNotExist()
        composeRule.onNodeWithTag(AssistantTestTags.FAB).assertIsDisplayed()
    }

    @Test
    fun send_isDisabledUntilSomethingIsTyped() {
        setContent()
        composeRule.onNodeWithTag(AssistantTestTags.FAB).performClick()
        composeRule.onNodeWithTag(AssistantTestTags.SEND).assertIsNotEnabled()
        composeRule.onNodeWithTag(AssistantTestTags.INPUT).performTextInput("help")
        composeRule.onNodeWithTag(AssistantTestTags.SEND).assertIsEnabled()
    }

    @Test
    fun sending_showsTheMessageAndTheReply() {
        featureScope.fakeFeature(bus, AppDestination.BUSINESS)
        setContent()
        composeRule.onNodeWithTag(AssistantTestTags.FAB).performClick()

        composeRule.onNodeWithTag(AssistantTestTags.INPUT).performTextInput("look for businesses starting with ab")
        composeRule.onNodeWithTag(AssistantTestTags.SEND).performClick()

        composeRule.onNodeWithText("look for businesses starting with ab").assertIsDisplayed()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTextCount("done ${TestSkill.SEARCH_THINGS}") == 1
        }
    }

    @Test
    fun imeSend_andStarterChips_work() {
        setContent()
        composeRule.onNodeWithTag(AssistantTestTags.FAB).performClick()

        composeRule.onNodeWithTag(AssistantTestTags.INPUT).performTextInput("asdf qwerty")
        composeRule.onNodeWithTag(AssistantTestTags.INPUT).performImeAction()
        composeRule.onNodeWithText("Sorry, I didn't get that", substring = true).assertIsDisplayed()

        composeRule.onNodeWithTag(AssistantTestTags.suggestion(0)).performClick()
        composeRule.onNodeWithText("Opening Business.").assertIsDisplayed()
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String) =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size
}
