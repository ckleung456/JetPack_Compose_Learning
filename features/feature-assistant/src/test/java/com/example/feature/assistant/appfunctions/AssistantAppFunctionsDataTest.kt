package com.example.feature.assistant.appfunctions

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.domain.Error
import com.example.domain.Kind
import com.example.domain.DataError
import com.example.domain.Result
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.feature.assistant.domain.AssistantActionExecutor
import com.example.feature.assistant.domain.AssistantConfig
import com.example.feature.assistant.domain.AssistantEngine
import com.example.feature.assistant.nlu.AssistantArgumentValidator
import com.example.feature.assistant.nlu.FtsIntentResolver
import com.example.feature.assistant.nlu.ResolverConfig
import com.example.feature.assistant.testCatalog
import com.example.feature.business.api.BusinessCategoryChoice
import com.example.feature.business.api.BusinessQueries
import com.example.feature.business.api.BusinessSearchResult
import com.example.feature.business.api.BusinessSummary
import com.example.feature.country.api.CountryQueries
import com.example.feature.country.api.CountrySummary
import com.example.feature.doordash.api.RestaurantQueries
import com.example.feature.doordash.api.RestaurantSummary
import com.example.shared.lib.assistant.AssistantCommandBus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.seconds

/** The data AppFunctions: they read the features' API queries and never touch the command bus or a screen. */
@RunWith(AndroidJUnit4::class)
class AssistantAppFunctionsDataTest {
    private class FakeBusinessQueries : BusinessQueries {
        val calls = mutableListOf<Pair<String, BusinessCategoryChoice>>()
        var error: Error? = null
        override suspend fun findBusinesses(query: String, category: BusinessCategoryChoice): Result<BusinessSearchResult, Error> {
            calls += query to category
            error?.let { return Result.Error(it) }
            return Result.Success(
                BusinessSearchResult(
                    "1 Main St",
                    listOf(BusinessSummary("p1", "Tony's", BusinessCategoryChoice.PIZZA, "4.5", 10, "$$", "0.4 mi", "1 Main St", isLiked = true))
                )
            )
        }
    }

    private val business = FakeBusinessQueries()
    private val countries = object : CountryQueries {
        override suspend fun findCountries(query: String): Result<List<CountrySummary>, Error> =
            Result.Success(listOf(CountrySummary("Canada", "CA", "Ottawa", "Americas", "English", "CAD")).filter { it.name.contains(query, true) })
    }
    private val restaurants = object : RestaurantQueries {
        override suspend fun findRestaurants(query: String): Result<List<RestaurantSummary>, Error> =
            Result.Success(listOf(RestaurantSummary(7, "Chipotle", "Mexican", "Open", "$0", isLiked = false)))
    }

    private val bus = AssistantCommandBus()
    private val catalog = testCatalog()
    private val executor = AssistantActionExecutor(bus, catalog, AssistantArgumentValidator(), AssistantConfig(commandTimeout = 1.seconds))
    private val functions = AssistantAppFunctions(
        context = ApplicationProvider.getApplicationContext(),
        executor = executor,
        engine = AssistantEngine(FtsIntentResolver(catalog, ResolverConfig()), executor, catalog, bus),
        businessQueries = business,
        countryQueries = countries,
        restaurantQueries = restaurants,
    )

    @Test
    fun `findBusinesses passes the query and category and returns the data`() = runTest {
        val result = functions.findBusinesses("tony", "Beer")
        assertEquals(listOf("tony" to BusinessCategoryChoice.BEER), business.calls)
        assertEquals("1 Main St", result.searchAddress)
        assertEquals(BusinessInfo("p1", "Tony's", "pizza", "4.5", 10, "$$", "0.4 mi", "1 Main St", true), result.toInfo().businesses.single())

        functions.findBusinesses("", " ")
        assertEquals(BusinessCategoryChoice.ALL, business.calls.last().second)
        // Data functions never open a screen.
        assertNull(bus.pendingCommand(com.example.domain.assistant.AppDestination.BUSINESS).value)
    }

    @Test
    fun `findBusinesses rejects an unknown category and reports load failures`() = runTest {
        expectFailure(AssistantOutcomeStatus.INVALID_ARGUMENT) { functions.findBusinesses("", "wine") }
        business.error = object : DataError {
            override val kind = Kind.NETWORK
            override val message = "offline"
        }
        val failure = expectFailure(AssistantOutcomeStatus.FAILED) { functions.findBusinesses("", "") }
        assertEquals("offline", failure.message)
    }

    @Test
    fun `findCountries and findRestaurants return mapped data`() = runTest {
        assertEquals(listOf(CountryInfo("Canada", "CA", "Ottawa", "Americas", "English", "CAD")), functions.findCountries("can").map { it.toInfo() })
        assertEquals(emptyList<CountrySummary>(), functions.findCountries("zz"))
        assertEquals(RestaurantInfo(7, "Chipotle", "Mexican", "Open", "$0", false), functions.findRestaurants("").single().toInfo())
    }

    private suspend fun expectFailure(status: AssistantOutcomeStatus, block: suspend () -> Unit): AssistantFunctionException {
        try {
            block()
        } catch (e: AssistantFunctionException) {
            assertEquals(status, e.status)
            return e
        }
        fail("Expected a $status failure")
        error("unreachable")
    }
}
