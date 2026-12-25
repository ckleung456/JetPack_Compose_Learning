package com.example.myapplication.assistant

// AssistantAppFunctions lives in :feature-assistant; it is tested here because only :app has every feature's skill.

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantOutcome
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.feature.assistant.appfunctions.AssistantAppFunctions
import com.example.feature.assistant.appfunctions.AssistantFunctionException
import com.example.feature.assistant.domain.AssistantActionExecutor
import com.example.feature.assistant.domain.AssistantCatalog
import com.example.feature.assistant.domain.AssistantConfig
import com.example.feature.assistant.domain.AssistantEngine
import com.example.feature.assistant.domain.GlobalAssistantSkill
import com.example.feature.assistant.nlu.AssistantArgumentValidator
import com.example.feature.assistant.nlu.FtsIntentResolver
import com.example.feature.assistant.nlu.ResolverConfig
import com.example.feature.business.api.BusinessCategoryChoice
import com.example.feature.business.api.BusinessQueries
import com.example.feature.business.assistant.BusinessAssistantSkill
import com.example.feature.country.api.CountryQueries
import com.example.feature.doordash.api.RestaurantQueries
import com.example.feature.country.assistant.CountryAssistantSkill
import com.example.feature.doordash.assistant.DoordashAssistantSkill
import com.example.feature.auth.assistant.AuthAssistantSkill
import com.example.feature.video.assistant.VideoAssistantSkill
import com.example.shared.lib.assistant.AssistantCommandBus
import com.example.shared.lib.assistant.NavigationRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.seconds


/** The AppFunction surface, wired like the app's Hilt graph, with fake features answering on the bus. */
@RunWith(AndroidJUnit4::class)
class AssistantAppFunctionsTest {
    private val bus = AssistantCommandBus()
    private val catalog = AssistantCatalog(
        setOf(GlobalAssistantSkill(), CountryAssistantSkill(), BusinessAssistantSkill(), DoordashAssistantSkill(), VideoAssistantSkill(), AuthAssistantSkill())
    )
    private val executor = AssistantActionExecutor(bus, catalog, AssistantArgumentValidator(), AssistantConfig(commandTimeout = 5.seconds))
    private val functions = AssistantAppFunctions(
        context = ApplicationProvider.getApplicationContext(),
        executor = executor,
        engine = AssistantEngine(FtsIntentResolver(catalog, ResolverConfig()), executor, catalog, bus),
        // The action functions under test never read data; data functions are tested in :feature-assistant.
        businessQueries = object : BusinessQueries {
            override suspend fun findBusinesses(query: String, category: BusinessCategoryChoice) = error("not used")
        },
        countryQueries = object : CountryQueries {
            override suspend fun findCountries(query: String) = error("not used")
        },
        restaurantQueries = object : RestaurantQueries {
            override suspend fun findRestaurants(query: String) = error("not used")
        },
    )

    private fun CoroutineScope.feature(
        destination: AppDestination,
        handled: MutableList<AssistantCommand> = mutableListOf(),
        status: AssistantOutcomeStatus = AssistantOutcomeStatus.SUCCESS,
    ) = launch {
        bus.pendingCommand(destination).filterNotNull().collect { command ->
            if (bus.consume(command)) {
                handled += command
                bus.report(AssistantOutcome(command.id, status, AssistantMessage.Text("${command.functionId} ${command.args}")))
            }
        }
    }

    private suspend fun expectFailure(status: AssistantOutcomeStatus, block: suspend () -> Unit) {
        try {
            block()
            fail("Expected a $status failure")
        } catch (e: AssistantFunctionException) {
            assertEquals(status, e.status)
        }
    }

    @Test
    fun `openFeature accepts synonyms and replies in the user's language`() = runTest {
        assertEquals("Opening Business.", functions.openFeature("Yelp"))
        assertEquals("Opening DoorDash.", functions.openFeature("restaurants"))
        assertEquals("Opening Settings.", functions.openFeature("settings"))
        expectFailure(AssistantOutcomeStatus.INVALID_ARGUMENT) { functions.openFeature("weather") }
    }

    @Test
    fun `setServerMode sends a settings command and rejects other values`() = runTest(UnconfinedTestDispatcher()) {
        val handled = mutableListOf<AssistantCommand>()
        backgroundScope.feature(AppDestination.SETTINGS, handled)

        functions.setServerMode(" Local ")
        expectFailure(AssistantOutcomeStatus.INVALID_ARGUMENT) { functions.setServerMode("sometimes") }

        assertEquals(listOf("set_server_mode" to mapOf("mode" to "local")), handled.map { it.functionId to it.args })
    }

    @Test
    fun `video functions open the feed with an optional autoplay choice`() = runTest(UnconfinedTestDispatcher()) {
        val handled = mutableListOf<AssistantCommand>()
        backgroundScope.feature(AppDestination.VIDEO, handled)

        assertEquals("Opening Videos.", functions.openFeature("clips"))
        functions.openVideos("")
        functions.openVideos(" OFF ")
        functions.setVideoAutoplay(enabled = true)
        expectFailure(AssistantOutcomeStatus.INVALID_ARGUMENT) { functions.openVideos("sometimes") }

        assertEquals(
            listOf(
                "open_video_feed" to emptyMap(),
                "open_video_feed" to mapOf("autoplay" to "off"),
                "set_video_autoplay" to mapOf("autoplay" to "on"),
            ),
            handled.map { it.functionId to it.args }
        )
    }

    @Test
    fun `feature functions run through the feature and return its reply`() = runTest(UnconfinedTestDispatcher()) {
        val handled = mutableListOf<AssistantCommand>()
        backgroundScope.feature(AppDestination.BUSINESS, handled)
        backgroundScope.feature(AppDestination.COUNTRIES, handled)
        backgroundScope.feature(AppDestination.DOORDASH, handled)

        assertEquals("search_businesses {query=ab}", functions.searchBusinesses("ab"))
        functions.filterBusinesses("Breweries")
        functions.setBusinessLiked("Tony's", liked = false)
        functions.searchCountries("ca")
        functions.openRestaurant("Chipotle")
        functions.refresh("doordash")

        assertEquals(
            listOf(
                "search_businesses" to mapOf("query" to "ab"),
                "filter_businesses" to mapOf("category" to "beer"),
                "set_business_liked" to mapOf("name" to "Tony's", "liked" to "false"),
                "search_countries" to mapOf("query" to "ca"),
                "open_restaurant" to mapOf("name" to "Chipotle"),
                "refresh_restaurants" to emptyMap(),
            ),
            handled.map { it.functionId to it.args }
        )
    }

    @Test
    fun `findBusinessesAt sends the address with the conditions, normalizing the category`() = runTest(UnconfinedTestDispatcher()) {
        val handled = mutableListOf<AssistantCommand>()
        backgroundScope.feature(AppDestination.BUSINESS, handled)

        functions.findBusinessesAt("1 Market St", "ab", "")
        functions.findBusinessesAt("500 Howard St", " ", "Pizzeria")
        expectFailure(AssistantOutcomeStatus.INVALID_ARGUMENT) { functions.findBusinessesAt(" ", "ab", "pizza") }
        expectFailure(AssistantOutcomeStatus.INVALID_ARGUMENT) { functions.findBusinessesAt("1 Market St", "", "wine") }

        assertEquals(
            listOf(
                "find_businesses" to mapOf("address" to "1 Market St", "query" to "ab", "category" to "all"),
                "find_businesses" to mapOf("address" to "500 Howard St", "category" to "pizza"),
            ),
            handled.map { it.functionId to it.args }
        )
    }

    @Test
    fun `handleRequest reads an address and conditions from one sentence`() = runTest(UnconfinedTestDispatcher()) {
        val handled = mutableListOf<AssistantCommand>()
        backgroundScope.feature(AppDestination.BUSINESS, handled)

        functions.handleRequest("find business at location 1 Market St with ab")
        functions.handleRequest("find business of pizza at location 500 Howard Street")

        assertEquals(
            listOf(
                mapOf("address" to "1 Market St", "query" to "ab", "category" to "all"),
                mapOf("address" to "500 Howard Street", "category" to "pizza"),
            ),
            handled.map { it.args }
        )
    }

    @Test
    fun `failures carry the feature's status`() = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.feature(AppDestination.BUSINESS, status = AssistantOutcomeStatus.NOT_FOUND)
        expectFailure(AssistantOutcomeStatus.NOT_FOUND) { functions.openBusiness("nowhere") }
        expectFailure(AssistantOutcomeStatus.INVALID_ARGUMENT) { functions.searchBusinesses("  ") }
        expectFailure(AssistantOutcomeStatus.INVALID_ARGUMENT) { functions.refresh("countries") }
    }

    @Test
    fun `handleRequest understands the user's own words`() = runTest(UnconfinedTestDispatcher()) {
        val handled = mutableListOf<AssistantCommand>()
        backgroundScope.feature(AppDestination.BUSINESS, handled)
        val navigation = mutableListOf<NavigationRequest>()
        backgroundScope.launch { bus.navigationRequests.collect { navigation += it } }

        val reply = functions.handleRequest("help me look for business starting with ab")

        assertEquals("search_businesses {query=ab}", reply)
        assertEquals(NavigationRequest.To(AppDestination.BUSINESS, popToRoot = true), navigation.single())
        expectFailure(AssistantOutcomeStatus.INVALID_ARGUMENT) { functions.handleRequest(" ") }
        assertTrue(handled.size == 1)
    }
}
