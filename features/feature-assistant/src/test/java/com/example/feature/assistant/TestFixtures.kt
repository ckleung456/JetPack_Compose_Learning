package com.example.feature.assistant

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantFunctionSpec
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantOutcome
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.domain.assistant.AssistantSkill
import com.example.domain.assistant.ParamSpec
import com.example.domain.assistant.ParamType
import com.example.feature.assistant.domain.AssistantCatalog
import com.example.feature.assistant.domain.GlobalAssistantSkill
import com.example.shared.lib.assistant.AssistantCommandBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val dispatcher: TestDispatcher = UnconfinedTestDispatcher()
) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

/** A small feature skill standing in for the real ones, which this module can't depend on. */
object TestSkill : AssistantSkill {
    const val SEARCH_THINGS = "search_things"
    const val OPEN_THING = "open_thing"
    /** Same phrasing as [OPEN_THING] in another feature, so "open zebrano" is ambiguous without context. */
    const val OPEN_PLACE = "open_place"
    const val PAINT = "paint"
    const val REFRESH_THINGS = "refresh_things"

    private fun msg(text: String) = AssistantMessage.Text(text)

    override val functions = listOf(
        AssistantFunctionSpec(
            id = SEARCH_THINGS,
            destination = AppDestination.BUSINESS,
            title = msg("Search things"),
            examples = listOf("search businesses {query}", "find places named {query}", "look for businesses starting with {query}"),
            params = listOf(ParamSpec("query", ParamType.FreeText, msg("What should I search for?"))),
        ),
        AssistantFunctionSpec(
            id = OPEN_THING,
            destination = AppDestination.DOORDASH,
            title = msg("Open a restaurant"),
            examples = listOf("open restaurant {name}", "open {name}", "tell me about {name}"),
            params = listOf(ParamSpec("name", ParamType.EntityName, msg("Which restaurant?"))),
        ),
        AssistantFunctionSpec(
            id = OPEN_PLACE,
            destination = AppDestination.BUSINESS,
            title = msg("Open a business"),
            examples = listOf("open business {name}", "open {name}", "tell me about {name}"),
            params = listOf(ParamSpec("name", ParamType.EntityName, msg("Which business?"))),
        ),
        AssistantFunctionSpec(
            id = PAINT,
            destination = AppDestination.COUNTRIES,
            title = msg("Paint the map"),
            examples = listOf("paint the map {color}", "color countries {color}"),
            params = listOf(
                ParamSpec("color", ParamType.Choice(linkedMapOf("red" to setOf("red", "crimson"), "blue" to setOf("blue", "navy"))), msg("Which color?"))
            ),
        ),
        AssistantFunctionSpec(
            id = REFRESH_THINGS,
            destination = AppDestination.BUSINESS,
            title = msg("Refresh businesses"),
            examples = listOf("refresh businesses", "reload the business list"),
        ),
    )
}

fun testCatalog() = AssistantCatalog(setOf(GlobalAssistantSkill(), TestSkill))

/**
 * Plays a feature: takes each command for [destination] off the bus and reports [respond]'s outcome,
 * like a list ViewModel does. Cancel the returned job to stop it.
 */
fun CoroutineScope.fakeFeature(
    bus: AssistantCommandBus,
    destination: AppDestination,
    handled: MutableList<AssistantCommand> = mutableListOf(),
    respond: (AssistantCommand) -> AssistantOutcome = { AssistantOutcome(it.id, AssistantOutcomeStatus.SUCCESS, AssistantMessage.Text("done ${it.functionId}")) },
): Job = launch {
    bus.pendingCommand(destination).filterNotNull().collect { command ->
        if (bus.consume(command)) {
            handled += command
            bus.report(respond(command))
        }
    }
}
