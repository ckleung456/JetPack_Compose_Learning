package com.example.myapplication

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.feature.assistant.ui.components.AssistantTestTags
import com.example.feature.business.ui.components.BusinessTestTags
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end test of the in-app assistant on a device: the real app, Hilt graph, NLU and feature ViewModels.
 * It checks navigation and the query the assistant put into each screen, never list data from the backends.
 */
@RunWith(AndroidJUnit4::class)
class AssistantChatNavigationTest {

    // Signed in before the activity starts, or it would open on the sign-in screen.
    @get:Rule(order = 0)
    val signedIn = SignedInRule()

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun navItem(title: String) = composeRule.onNode(hasText(title) and isSelectable())

    private fun waitFor(matcher: SemanticsMatcher, timeoutMillis: Long = 10_000) =
        composeRule.waitUntil(timeoutMillis) { composeRule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForScreen(title: String) = composeRule.waitUntil(10_000) {
        composeRule.onAllNodes(hasText(title)).fetchSemanticsNodes().size == 2
    }

    private fun ask(text: String) {
        if (composeRule.onAllNodes(hasTestTag(AssistantTestTags.PANEL)).fetchSemanticsNodes().isEmpty()) {
            composeRule.onNode(hasTestTag(AssistantTestTags.FAB)).performClick()
        }
        composeRule.onNode(hasTestTag(AssistantTestTags.INPUT)).performTextInput(text)
        composeRule.onNode(hasTestTag(AssistantTestTags.SEND)).performClick()
    }

    private fun closeChat() = composeRule.onNode(hasTestTag(AssistantTestTags.CLOSE)).performClick()

    @Test
    fun floatingButtonIsOnEveryTab() {
        listOf("Countries", "Doordash", "Business").forEach { tab ->
            navItem(tab).performClick()
            waitForScreen(tab)
            composeRule.onNode(hasTestTag(AssistantTestTags.FAB)).assertExists()
        }
    }

    @Test
    fun openBusiness_switchesToTheBusinessTab() {
        waitForScreen("Countries")
        ask("open business")
        waitFor(hasText("Opening Business."))
        navItem("Business").assertIsSelected()
    }

    @Test
    fun goToRestaurants_switchesToDoordash() {
        waitForScreen("Countries")
        ask("take me to the restaurants")
        waitFor(hasText("Opening DoorDash."))
        navItem("Doordash").assertIsSelected()
    }

    @Test
    fun businessSearchFromCountries_opensBusinessAndSearches() {
        waitForScreen("Countries")
        ask("help me look for business starting with ab")

        // The Business tab opens and its search field holds the query; the reply comes once the list is loaded.
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasText("Business") and isSelectable()).fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodes(hasTestTag(BusinessTestTags.SEARCH_FIELD) and hasText("ab", substring = false))
                    .fetchSemanticsNodes().isNotEmpty()
        }
        navItem("Business").assertIsSelected()
        waitFor(hasText("Searching businesses for \"ab\"."), timeoutMillis = 20_000)
    }

    @Test
    fun findBusinessAtAnAddress_movesBusinessThereAndRepliesWithTheMatches() {
        waitForScreen("Countries")
        ask("find business of pizza at location 500 Howard Street")

        // Business opens on the new address, and the reply (after the list loads there) names it.
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasText("Business") and isSelectable()).fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodes(hasText("500 Howard Street")).fetchSemanticsNodes().isNotEmpty()
        }
        navItem("Business").assertIsSelected()
        composeRule.waitUntil(20_000) {
            listOf("Pizza places near 500 Howard Street", "Nothing matched near 500 Howard Street").any {
                composeRule.onAllNodes(hasText(it, substring = true)).fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    @Test
    fun countrySearch_opensTheSearchBarWithTheQuery() {
        navItem("Business").performClick()
        waitForScreen("Business")
        ask("find countries starting with can")
        closeChat()

        navItem("Countries").assertIsSelected()
        // Countries must load before the search bar can open; that needs the network.
        waitFor(hasSetTextAction() and hasText("can"), timeoutMillis = 20_000)
    }
}
