package com.example.shared.lib.assistant

import app.cash.turbine.test
import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantOutcome
import com.example.domain.assistant.AssistantOutcomeStatus
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantCommandBusTest {
    private val bus = AssistantCommandBus()
    private val observe = ObserveAssistantCommandsUseCase(bus)

    private fun command(destination: AppDestination = AppDestination.BUSINESS, query: String = "ab") =
        AssistantCommand(functionId = "search", destination = destination, args = mapOf("query" to query))

    @Test
    fun `dispatch asks the shell to open the feature at its root`() = runTest {
        bus.navigationRequests.test {
            bus.dispatch(command(AppDestination.COUNTRIES))
            assertEquals(NavigationRequest.To(AppDestination.COUNTRIES, popToRoot = true), awaitItem())
        }
    }

    @Test
    fun `a command sent before anyone listens is delivered once`() = runTest {
        val sent = command()
        bus.dispatch(sent)

        observe(AppDestination.BUSINESS).test {
            assertEquals(sent, awaitItem())
            expectNoEvents()
        }
        assertNull(bus.pendingCommand(AppDestination.BUSINESS).value)
    }

    @Test
    fun `commands only reach their own feature`() = runTest {
        bus.dispatch(command(AppDestination.DOORDASH))

        observe(AppDestination.BUSINESS).test { expectNoEvents() }
        assertEquals(AppDestination.DOORDASH, bus.pendingCommand(AppDestination.DOORDASH).value?.destination)
    }

    @Test
    fun `only one collector takes a command`() = runTest(UnconfinedTestDispatcher()) {
        val first = mutableListOf<AssistantCommand>()
        val second = mutableListOf<AssistantCommand>()
        backgroundScope.launch { observe(AppDestination.BUSINESS).toList(first) }
        backgroundScope.launch { observe(AppDestination.BUSINESS).toList(second) }

        bus.dispatch(command(query = "one"))
        bus.dispatch(command(query = "two"))

        assertEquals(listOf("one", "two"), (first + second).mapNotNull { it.arg("query") }.sorted())
    }

    @Test
    fun `a newer unconsumed command replaces the older one, which is reported as superseded`() = runTest {
        val older = command(query = "old")
        val newer = command(query = "new")
        bus.outcomes.test {
            bus.dispatch(older)
            bus.dispatch(newer)
            assertEquals(AssistantOutcome(older.id, AssistantOutcomeStatus.SUPERSEDED), awaitItem())
        }
        assertEquals(newer, bus.pendingCommand(AppDestination.BUSINESS).value)
    }

    @Test
    fun `consuming a stale command does not clear a newer one`() {
        val older = command(query = "old")
        val newer = command(query = "new")
        bus.dispatch(older)
        bus.dispatch(newer)

        assertFalse(bus.consume(older))
        assertTrue(bus.consume(newer))
        assertFalse(bus.consume(newer))
    }

    @Test
    fun `outcomes reach subscribers`() = runTest {
        val outcome = AssistantOutcome("id-1", AssistantOutcomeStatus.SUCCESS)
        bus.outcomes.test {
            ReportAssistantOutcomeUseCase(bus)(outcome)
            assertEquals(outcome, awaitItem())
        }
    }

    @Test
    fun `back and current destination`() = runTest {
        bus.navigationRequests.test {
            bus.navigate(NavigationRequest.Back)
            assertEquals(NavigationRequest.Back, awaitItem())
        }
        assertNull(bus.currentDestination.value)
        bus.setCurrentDestination(AppDestination.DOORDASH)
        assertEquals(AppDestination.DOORDASH, bus.currentDestination.value)
    }
}
