package com.example.feature.assistant.domain

import app.cash.turbine.test
import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantFunctionSpec
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantOutcome
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.domain.assistant.AssistantSkill
import com.example.feature.assistant.R
import com.example.feature.assistant.TestSkill
import com.example.feature.assistant.fakeFeature
import com.example.feature.assistant.nlu.AssistantArgumentValidator
import com.example.feature.assistant.nlu.FtsIntentResolver
import com.example.feature.assistant.nlu.PendingParam
import com.example.feature.assistant.nlu.ResolverConfig
import com.example.feature.assistant.testCatalog
import com.example.shared.lib.assistant.AssistantCommandBus
import com.example.shared.lib.assistant.NavigationRequest
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class AssistantCatalogTest {
    @Test
    fun `gathers functions from every skill`() {
        val catalog = testCatalog()
        assertTrue(catalog.find(GlobalAssistantSkill.OPEN_FEATURE) != null)
        assertTrue(catalog.find(TestSkill.SEARCH_THINGS) != null)
        assertNull(catalog.find("missing"))
    }

    @Test
    fun `rejects duplicate function ids`() {
        val duplicate = object : AssistantSkill {
            override val functions = listOf(
                AssistantFunctionSpec(TestSkill.SEARCH_THINGS, null, AssistantMessage.Text("dup"), listOf("dup"))
            )
        }
        try {
            AssistantCatalog(setOf(TestSkill, duplicate))
            fail("Expected duplicate ids to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains(TestSkill.SEARCH_THINGS))
        }
    }
}

class AssistantActionExecutorTest {
    private val bus = AssistantCommandBus()
    private val catalog = testCatalog()
    private val executor = AssistantActionExecutor(bus, catalog, AssistantArgumentValidator(), AssistantConfig(commandTimeout = 5.seconds))

    @Test
    fun `opens a section without waiting for anyone`() = runTest {
        bus.navigationRequests.test {
            val outcome = executor.execute(AssistantCommand(GlobalAssistantSkill.OPEN_FEATURE, null, mapOf("destination" to "Yelp")))
            assertEquals(AssistantOutcomeStatus.SUCCESS, outcome.status)
            assertEquals(AssistantMessage.Resource(R.string.assistant_opened_business), outcome.message)
            assertEquals(NavigationRequest.To(AppDestination.BUSINESS, popToRoot = false), awaitItem())
        }
    }

    @Test
    fun `goes back and shows help`() = runTest {
        bus.navigationRequests.test {
            assertTrue(executor.execute(AssistantCommand(GlobalAssistantSkill.GO_BACK, null)).isSuccess)
            assertEquals(NavigationRequest.Back, awaitItem())
        }
        assertEquals(
            AssistantMessage.Resource(R.string.assistant_help),
            executor.execute(AssistantCommand(GlobalAssistantSkill.HELP, null)).message
        )
    }

    @Test
    fun `hands a feature command to its feature and returns the feature's answer`() = runTest(UnconfinedTestDispatcher()) {
        val handled = mutableListOf<AssistantCommand>()
        val feature = backgroundScope.fakeFeature(bus, AppDestination.BUSINESS, handled)
        bus.navigationRequests.test {
            val outcome = executor.execute(AssistantCommand(TestSkill.SEARCH_THINGS, null, mapOf("query" to " ab ")))
            assertEquals(AssistantMessage.Text("done ${TestSkill.SEARCH_THINGS}"), outcome.message)
            assertEquals(NavigationRequest.To(AppDestination.BUSINESS, popToRoot = true), awaitItem())
        }
        assertEquals(listOf(mapOf("query" to "ab")), handled.map { it.args })
        assertEquals(AppDestination.BUSINESS, handled.single().destination)
        feature.cancel()
    }

    @Test
    fun `waits for a feature that appears later`() = runTest(UnconfinedTestDispatcher()) {
        val command = AssistantCommand(TestSkill.OPEN_THING, null, mapOf("name" to "zebrano"))
        var outcome: AssistantOutcome? = null
        val call = backgroundScope.launch { outcome = executor.execute(command) }
        assertNull(outcome)
        backgroundScope.fakeFeature(bus, AppDestination.DOORDASH)
        call.join()
        assertEquals(AssistantOutcomeStatus.SUCCESS, outcome!!.status)
    }

    @Test
    fun `times out when no feature answers`() = runTest {
        val outcome = executor.execute(AssistantCommand(TestSkill.REFRESH_THINGS, null))
        assertEquals(AssistantOutcomeStatus.TIMEOUT, outcome.status)
    }

    @Test
    fun `rejects missing, invalid and unknown commands before dispatching`() = runTest {
        val missing = executor.execute(AssistantCommand(TestSkill.SEARCH_THINGS, null))
        assertEquals(AssistantOutcomeStatus.INVALID_ARGUMENT, missing.status)
        assertEquals(AssistantMessage.Text("What should I search for?"), missing.message)
        assertEquals(
            AssistantOutcomeStatus.INVALID_ARGUMENT,
            executor.execute(AssistantCommand(TestSkill.PAINT, null, mapOf("color" to "green"))).status
        )
        assertEquals(AssistantOutcomeStatus.INVALID_ARGUMENT, executor.execute(AssistantCommand("nope", null)).status)
        assertNull(bus.pendingCommand(AppDestination.BUSINESS).value)
    }
}

class AssistantEngineTest {
    private val bus = AssistantCommandBus()
    private val catalog = testCatalog()
    private val executor = AssistantActionExecutor(bus, catalog, AssistantArgumentValidator(), AssistantConfig(commandTimeout = 5.seconds))
    private val engine = AssistantEngine(FtsIntentResolver(catalog, ResolverConfig()), executor, catalog, bus)

    @Test
    fun `runs a request and replies with the feature's message`() = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.fakeFeature(bus, AppDestination.BUSINESS)
        val turn = engine.handle("look for businesses starting with ab")
        assertEquals(listOf(AssistantMessage.Text("done ${TestSkill.SEARCH_THINGS}")), turn.replies)
        assertTrue(turn.isComplete)
    }

    @Test
    fun `runs compound requests in order, each on the screen the last one opened`() = runTest(UnconfinedTestDispatcher()) {
        val handled = mutableListOf<AssistantCommand>()
        backgroundScope.fakeFeature(bus, AppDestination.DOORDASH, handled)
        val turn = engine.handle("open doordash, then open zebrano")
        assertEquals(2, turn.replies.size)
        assertEquals(AssistantMessage.Resource(R.string.assistant_opened_doordash), turn.replies.first())
        assertEquals(listOf(TestSkill.OPEN_THING), handled.map { it.functionId })
    }

    @Test
    fun `stops a compound request at the first failure`() = runTest(UnconfinedTestDispatcher()) {
        val handled = mutableListOf<AssistantCommand>()
        backgroundScope.fakeFeature(bus, AppDestination.DOORDASH, handled) {
            AssistantOutcome(it.id, AssistantOutcomeStatus.NOT_FOUND, AssistantMessage.Text("no such place"))
        }
        backgroundScope.fakeFeature(bus, AppDestination.BUSINESS, handled)
        val turn = engine.handle("open restaurant zebrano then refresh businesses")
        assertEquals(listOf(AssistantMessage.Text("no such place")), turn.replies)
        assertEquals(1, handled.size)
    }

    @Test
    fun `asks for a missing value and uses the next message as the answer`() = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.fakeFeature(bus, AppDestination.BUSINESS)
        val ask = engine.handle("search businesses")
        assertEquals(listOf(AssistantMessage.Text("What should I search for?")), ask.replies)
        assertEquals(PendingParam(TestSkill.SEARCH_THINGS, emptyMap(), "query"), ask.pending)

        val answer = engine.handle("golden boy", ask.pending)
        assertTrue(answer.isComplete)
        assertNull(answer.pending)
    }

    @Test
    fun `a new request replaces an unanswered question`() = runTest {
        val turn = engine.handle("go back", PendingParam(TestSkill.SEARCH_THINGS, emptyMap(), "query"))
        assertEquals(listOf(AssistantMessage.Resource(R.string.assistant_went_back)), turn.replies)
    }

    @Test
    fun `offers choices when unsure, then runs the chosen one`() = runTest(UnconfinedTestDispatcher()) {
        val clarify = engine.handle("open zebrano")
        assertEquals(listOf(AssistantMessage.Resource(R.string.assistant_clarify)), clarify.replies)
        val choice = clarify.suggestions.filterIsInstance<AssistantSuggestion.Choose>().first { it.functionId == TestSkill.OPEN_THING }

        backgroundScope.fakeFeature(bus, AppDestination.DOORDASH)
        val turn = engine.choose(choice.functionId, choice.text)
        assertTrue(turn.isComplete)
    }

    @Test
    fun `explains what it can do when it does not understand`() = runTest {
        val turn = engine.handle("asdf qwerty")
        assertEquals(listOf(AssistantMessage.Resource(R.string.assistant_not_understood)), turn.replies)
        assertEquals(AssistantEngine.starterSuggestions, turn.suggestions)
        assertEquals(AssistantEngine.starterSuggestions, engine.handle("help").suggestions)
    }

    @Test
    fun `splits compound requests`() {
        assertEquals(listOf("open business", "show only beer"), AssistantEngine.splitCompound("open business and then show only beer"))
        assertEquals(listOf("a", "b", "c"), AssistantEngine.splitCompound("a, then b after that c"))
        assertEquals(listOf("bank and trust"), AssistantEngine.splitCompound("bank and trust"))
    }
}
