package com.example.feature.business.assistant

import com.example.feature.business.likedIdsNow
import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantOutcome
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.feature.business.FakeBusinessRemoteRepository
import com.example.feature.business.api.BusinessAssistantContract
import com.example.feature.business.api.BusinessCategoryChoice
import com.example.feature.business.api.BusinessRequest
import com.example.feature.business.FakeLocationAddressProvider
import com.example.feature.business.MainDispatcherRule
import com.example.feature.business.R
import com.example.feature.business.business
import com.example.feature.business.fakeBusinessLocalRepository
import com.example.feature.business.model.domain.BusinessFilter
import com.example.feature.business.model.domain.BusinessListEvent
import com.example.feature.business.ui.businessList.BusinessesViewModel
import com.example.feature.business.usecase.BuildBusinessSectionsUseCase
import com.example.feature.business.usecase.GetCurrentAddressUseCase
import com.example.feature.business.usecase.ObserveLikedBusinessIdsUseCase
import com.example.feature.business.usecase.SearchPizzaAndBeerUseCase
import com.example.feature.business.usecase.ToggleBusinessLikeUseCase
import com.example.shared.lib.assistant.AssistantCommandBus
import com.example.shared.lib.assistant.ObserveAssistantCommandsUseCase
import com.example.shared.lib.assistant.ReportAssistantOutcomeUseCase
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds

class BusinessAssistantSkillTest {
    private val skill = BusinessAssistantSkill()

    @Test
    fun `every function is described well enough to be found`() {
        assertEquals(skill.functions.size, skill.functions.map { it.id }.toSet().size)
        skill.functions.forEach { spec ->
            assertEquals(AppDestination.BUSINESS, spec.destination)
            assertTrue("${spec.id} needs at least 4 examples", spec.examples.size >= 4)
            val placeholders = spec.examples.flatMap { Regex("\\{(\\w+)\\}").findAll(it).map { m -> m.groupValues[1] } }.toSet()
            assertTrue("${spec.id} uses unknown placeholders $placeholders", placeholders.all { spec.param(it) != null })
        }
    }

    @Test
    fun `maps commands to requests`() {
        fun cmd(id: String, vararg args: Pair<String, String>) = AssistantCommand(id, AppDestination.BUSINESS, args.toMap())
        val s = BusinessAssistantContract
        assertEquals(BusinessRequest.Search("ab"), BusinessRequest.from(cmd(s.SEARCH, s.PARAM_QUERY to "ab")))
        assertEquals(BusinessRequest.Filter(BusinessCategoryChoice.BEER), BusinessRequest.from(cmd(s.FILTER, s.PARAM_CATEGORY to "beer")))
        assertEquals(BusinessRequest.SetLiked("x", liked = false), BusinessRequest.from(cmd(s.SET_LIKED, s.PARAM_NAME to "x", s.PARAM_LIKED to "false")))
        assertEquals(BusinessRequest.SetLiked("x", liked = true), BusinessRequest.from(cmd(s.SET_LIKED, s.PARAM_NAME to "x")))
        assertEquals(BusinessRequest.UseCurrentLocation, BusinessRequest.from(cmd(s.USE_CURRENT_LOCATION)))
        assertNull(BusinessRequest.from(cmd(s.SEARCH)))
        assertNull(BusinessRequest.from(cmd(s.FILTER, s.PARAM_CATEGORY to "wine")))
        assertNull(BusinessRequest.from(cmd("other")))
        assertTrue(BusinessAssistantSkill.categoryChoice.options.keys.containsAll(listOf("pizza", "beer", "all")))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class BusinessesViewModelAssistantTest {
    @get:Rule
    val mainRule = MainDispatcherRule()

    private val bus = AssistantCommandBus()
    private val repository = FakeBusinessRemoteRepository(
        pizza = listOf(business(id = "p1", name = "Tony's Pizza Napoletana"), business(id = "p2", name = "Golden Boy Pizza")),
        beer = listOf(business(id = "b1", name = "Zeitgeist"))
    )
    private val localRepository = fakeBusinessLocalRepository()

    private fun viewModel() = BusinessesViewModel(
        savedStateHandle = SavedStateHandle(),
        searchPizzaAndBeerUseCase = SearchPizzaAndBeerUseCase(repository, localRepository),
        buildBusinessSectionsUseCase = BuildBusinessSectionsUseCase(),
        getCurrentAddressUseCase = GetCurrentAddressUseCase(FakeLocationAddressProvider()),
        observeLikedBusinessIdsUseCase = ObserveLikedBusinessIdsUseCase(localRepository),
        toggleBusinessLikeUseCase = ToggleBusinessLikeUseCase(localRepository),
        observeAssistantCommandsUseCase = ObserveAssistantCommandsUseCase(bus),
        reportAssistantOutcomeUseCase = ReportAssistantOutcomeUseCase(bus)
    )

    private fun TestScope.outcomes(): List<AssistantOutcome> {
        val list = mutableListOf<AssistantOutcome>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { bus.outcomes.toList(list) }
        return list
    }

    private fun TestScope.subscribe(viewModel: BusinessesViewModel) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
    }

    private fun send(functionId: String, vararg args: Pair<String, String>) =
        AssistantCommand(functionId, AppDestination.BUSINESS, args.toMap()).also(bus::dispatch)

    private val s = BusinessAssistantContract

    @Test
    fun `search sets the query and shows every category`() = runTest {
        val outcomes = outcomes()
        val vm = viewModel()
        subscribe(vm)
        vm.onAction(com.example.feature.business.model.domain.BusinessListAction.OnFilterSelect(BusinessFilter.BEER))

        val command = send(s.SEARCH, s.PARAM_QUERY to "ab")

        assertEquals("ab", vm.uiState.value.searchQuery)
        assertEquals(BusinessFilter.ALL, vm.uiState.value.filter)
        assertEquals(
            AssistantOutcome(command.id, AssistantOutcomeStatus.SUCCESS, AssistantMessage.Resource(R.string.assistant_business_searched, listOf("ab"))),
            outcomes.single()
        )
    }

    @Test
    fun `a command sent before the screen exists is applied when it is created`() = runTest {
        val outcomes = outcomes()
        send(s.FILTER, s.PARAM_CATEGORY to "beer")

        val vm = viewModel()
        subscribe(vm)
        assertEquals(BusinessFilter.BEER, vm.uiState.value.filter)
        assertEquals(AssistantOutcomeStatus.SUCCESS, outcomes.single().status)
        assertNull(bus.pendingCommand(AppDestination.BUSINESS).value)
    }

    @Test
    fun `changing the address reloads near it`() = runTest {
        val vm = viewModel()
        subscribe(vm)
        send(s.SET_ADDRESS, s.PARAM_ADDRESS to "1 Market St")

        assertEquals("1 Market St", vm.uiState.value.address)
        assertEquals("1 Market St", repository.requestedLocations.last())
    }

    @Test
    fun `current location asks the screen for permission`() = runTest {
        val vm = viewModel()
        vm.events.test {
            send(s.USE_CURRENT_LOCATION)
            assertEquals(BusinessListEvent.RequestLocationPermission, awaitItem())
        }
    }

    @Test
    fun `opens a business by a loose name once the list has loaded`() = runTest {
        val outcomes = outcomes()
        val vm = viewModel()
        vm.events.test {
            send(s.OPEN, s.PARAM_NAME to "tonys pizza")
            subscribe(vm) // the screen appears and loads the list
            assertEquals(BusinessListEvent.NavigateToDetail("p1"), awaitItem())
        }
        assertEquals(
            AssistantMessage.Resource(R.string.assistant_business_opened, listOf("Tony's Pizza Napoletana")),
            outcomes.single().message
        )
    }

    @Test
    fun `reports a name it cannot find, with close matches`() = runTest {
        val outcomes = outcomes()
        val vm = viewModel()
        subscribe(vm)
        send(s.OPEN, s.PARAM_NAME to "pizzeria")

        val outcome = outcomes.single()
        assertEquals(AssistantOutcomeStatus.NOT_FOUND, outcome.status)
        val message = outcome.message as AssistantMessage.Resource
        assertEquals(R.string.assistant_business_not_found_suggest, message.resId)
        assertTrue(message.args[1].contains("Pizza"))
    }

    @Test
    fun `likes only when the status differs`() = runTest {
        val outcomes = outcomes()
        val vm = viewModel()
        subscribe(vm)

        send(s.SET_LIKED, s.PARAM_NAME to "golden boy", s.PARAM_LIKED to "true")
        assertTrue("p2" in localRepository.likedIdsNow())
        send(s.SET_LIKED, s.PARAM_NAME to "golden boy", s.PARAM_LIKED to "true")
        assertTrue("p2" in localRepository.likedIdsNow())
        send(s.SET_LIKED, s.PARAM_NAME to "golden boy", s.PARAM_LIKED to "false")
        assertFalse("p2" in localRepository.likedIdsNow())

        assertEquals(
            listOf(R.string.assistant_business_liked, R.string.assistant_business_already_liked, R.string.assistant_business_unliked),
            outcomes.map { (it.message as AssistantMessage.Resource).resId }
        )
    }

    @Test
    fun `fails clearly when the list cannot load`() = runTest {
        repository.pizzaError = IOException("down")
        repository.beerError = IOException("down")
        val outcomes = outcomes()
        val vm = viewModel()
        subscribe(vm)
        send(s.OPEN, s.PARAM_NAME to "tony")
        advanceTimeBy((BusinessesViewModel.ASSISTANT_LOAD_WAIT_MILLIS + 1).milliseconds)

        assertEquals(AssistantOutcomeStatus.FAILED, outcomes.single().status)
        assertEquals(AssistantMessage.Resource(R.string.assistant_business_load_failed), outcomes.single().message)
    }

    @Test
    fun `refresh reloads`() = runTest {
        val vm = viewModel()
        subscribe(vm)
        val before = repository.requestedLocations.size
        send(s.REFRESH)
        assertTrue(repository.requestedLocations.size > before)
    }

    @Test
    fun `find moves to the address, applies the conditions and lists the matches`() = runTest {
        repository.pizzaByLocation["1 Market St"] = listOf(
            business(id = "m1", name = "Abbot's Pizza"), business(id = "m2", name = "Slab Pizza"), business(id = "m3", name = "Market Pizza"),
        )
        val outcomes = outcomes()
        val vm = viewModel()
        subscribe(vm)

        val command = send(s.FIND, s.PARAM_ADDRESS to "1 Market St", s.PARAM_QUERY to "ab", s.PARAM_CATEGORY to "pizza")

        with(vm.uiState.value) {
            assertEquals("1 Market St", address)
            assertEquals(BusinessFilter.PIZZA, filter)
            assertEquals("ab", searchQuery)
        }
        assertEquals("1 Market St", repository.requestedLocations.last())
        assertEquals(
            AssistantOutcome(
                command.id, AssistantOutcomeStatus.SUCCESS,
                AssistantMessage.Resource(R.string.assistant_business_found_pizza_query, listOf("2", "1 Market St", "Abbot's Pizza, Slab Pizza", "ab")),
            ),
            outcomes.single()
        )
    }

    @Test
    fun `find with only an address shows every category and doesn't reload an address already shown`() = runTest {
        val outcomes = outcomes()
        val vm = viewModel()
        subscribe(vm)
        vm.onAction(com.example.feature.business.model.domain.BusinessListAction.OnFilterSelect(BusinessFilter.BEER))
        val address = vm.uiState.value.address
        val loads = repository.requestedLocations.size

        send(s.FIND, s.PARAM_ADDRESS to address, s.PARAM_CATEGORY to "all")

        assertEquals(loads, repository.requestedLocations.size)
        assertEquals(BusinessFilter.ALL, vm.uiState.value.filter)
        assertEquals(
            AssistantMessage.Resource(
                R.string.assistant_business_found_all,
                listOf("3", address, "Golden Boy Pizza, Tony's Pizza Napoletana, Zeitgeist", ""),
            ),
            outcomes.single().message
        )
    }

    @Test
    fun `find lists at most five names, says when nothing matches, and fails if nothing loads`() = runTest {
        repository.pizzaByLocation["Big St"] = (1..7).map { business(id = "x$it", name = "Pizza $it") }
        val outcomes = outcomes()
        val vm = viewModel()
        subscribe(vm)

        send(s.FIND, s.PARAM_ADDRESS to "Big St", s.PARAM_CATEGORY to "pizza")
        val many = outcomes.last().message as AssistantMessage.Resource
        assertEquals("7", many.args[0])
        assertEquals("Pizza 1, Pizza 2, Pizza 3, Pizza 4, Pizza 5, …", many.args[2])

        send(s.FIND, s.PARAM_ADDRESS to "Big St", s.PARAM_QUERY to "zzz", s.PARAM_CATEGORY to "all")
        assertEquals(AssistantMessage.Resource(R.string.assistant_business_found_none, listOf("Big St")), outcomes.last().message)

        repository.pizzaError = IOException("down")
        repository.beerError = IOException("down")
        send(s.FIND, s.PARAM_ADDRESS to "Nowhere", s.PARAM_CATEGORY to "all")
        advanceTimeBy((BusinessesViewModel.ASSISTANT_LOAD_WAIT_MILLIS + 1).milliseconds)
        assertEquals(AssistantOutcomeStatus.FAILED, outcomes.last().status)
        assertEquals("Nowhere", vm.uiState.value.address)
    }
}
