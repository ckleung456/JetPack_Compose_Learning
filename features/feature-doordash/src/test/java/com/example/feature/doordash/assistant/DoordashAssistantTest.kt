package com.example.feature.doordash.assistant

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.feature.doordash.FakeDoorDashAPIs
import com.example.feature.doordash.api.DoordashAssistantContract
import com.example.feature.doordash.api.DoordashRequest
import com.example.feature.doordash.FakeLikedDao
import com.example.feature.doordash.MainDispatcherRule
import com.example.feature.doordash.R
import com.example.feature.doordash.model.domain.LikedStatus
import com.example.feature.doordash.module.domain.DoordashDbRepository
import com.example.feature.doordash.module.network.DoorDashRepository
import com.example.feature.doordash.restaurant
import com.example.feature.doordash.ui.resturantList.RestaurantListsViewModel
import com.example.feature.doordash.usecase.GetNearByRestaurantsUseCase
import com.example.feature.doordash.usecase.LikeRestaurantUseCase
import com.example.presentation.model.UIState
import com.example.shared.lib.assistant.AssistantCommandBus
import com.example.shared.lib.assistant.ObserveAssistantCommandsUseCase
import com.example.shared.lib.assistant.ReportAssistantOutcomeUseCase
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DoordashAssistantSkillTest {
    @Test
    fun `every function is described well enough to be found`() {
        val functions = DoordashAssistantSkill().functions
        assertEquals(functions.size, functions.map { it.id }.toSet().size)
        functions.forEach { spec ->
            assertEquals(AppDestination.DOORDASH, spec.destination)
            assertTrue("${spec.id} needs at least 4 examples", spec.examples.size >= 4)
        }
    }

    @Test
    fun `maps commands to requests`() {
        fun cmd(id: String, vararg args: Pair<String, String>) = AssistantCommand(id, AppDestination.DOORDASH, args.toMap())
        val s = DoordashAssistantContract
        assertEquals(DoordashRequest.Refresh, DoordashRequest.from(cmd(s.REFRESH)))
        assertEquals(DoordashRequest.Open("x"), DoordashRequest.from(cmd(s.OPEN, s.PARAM_NAME to "x")))
        assertEquals(DoordashRequest.SetLiked("x", false), DoordashRequest.from(cmd(s.SET_LIKED, s.PARAM_NAME to "x", s.PARAM_LIKED to "false")))
        assertNull(DoordashRequest.from(cmd(s.OPEN)))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class RestaurantListsViewModelAssistantTest {
    @get:Rule
    val mainRule = MainDispatcherRule()

    private val bus = AssistantCommandBus()
    private val apis = FakeDoorDashAPIs(restaurants = listOf(restaurant(1), restaurant(2)))
    private val local = DoordashDbRepository(FakeLikedDao())

    private fun viewModel() = RestaurantListsViewModel(
        savedStateHandle = SavedStateHandle(),
        getRestaurantListUseCase = GetNearByRestaurantsUseCase(DoorDashRepository(apis), local),
        likeRestaurantUseCase = LikeRestaurantUseCase(local),
        observeAssistantCommandsUseCase = ObserveAssistantCommandsUseCase(bus),
        reportAssistantOutcomeUseCase = ReportAssistantOutcomeUseCase(bus)
    )

    private suspend fun TestScope.loaded(): RestaurantListsViewModel {
        val vm = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        vm.uiState.first { it is UIState.Success }
        return vm
    }

    private fun send(functionId: String, vararg args: Pair<String, String>) =
        AssistantCommand(functionId, AppDestination.DOORDASH, args.toMap()).also(bus::dispatch)

    private val s = DoordashAssistantContract

    @Test
    fun `opens a restaurant by a loose name`() = runTest {
        val vm = loaded()
        vm.selectedRestaurant.test {
            send(s.OPEN, s.PARAM_NAME to "restaurant 2")
            assertEquals(2L, awaitItem())
        }
    }

    @Test
    fun `likes and unlikes only when the status differs`() = runTest {
        val vm = loaded()
        bus.outcomes.test {
            send(s.SET_LIKED, s.PARAM_NAME to "Restaurant 1", s.PARAM_LIKED to "true")
            assertEquals(AssistantMessage.Resource(R.string.assistant_restaurant_liked, listOf("Restaurant 1")), awaitItem().message)
            assertEquals(LikedStatus.LIKED, local.getLikedStatusById(1))

            send(s.SET_LIKED, s.PARAM_NAME to "Restaurant 1", s.PARAM_LIKED to "true")
            assertEquals(AssistantMessage.Resource(R.string.assistant_restaurant_already_liked, listOf("Restaurant 1")), awaitItem().message)

            send(s.SET_LIKED, s.PARAM_NAME to "Restaurant 1", s.PARAM_LIKED to "false")
            assertEquals(AssistantMessage.Resource(R.string.assistant_restaurant_unliked, listOf("Restaurant 1")), awaitItem().message)
        }
        val row = (vm.uiState.value as UIState.Success).data.first { it.first.id == 1L }
        assertEquals(LikedStatus.UN_LIKED, row.second)
    }

    @Test
    fun `reports a restaurant it cannot find`() = runTest {
        loaded()
        bus.outcomes.test {
            send(s.OPEN, s.PARAM_NAME to "zzzz")
            assertEquals(AssistantOutcomeStatus.NOT_FOUND, awaitItem().status)
        }
    }

    @Test
    fun `refresh reloads the list`() = runTest {
        loaded()
        bus.outcomes.test {
            send(s.REFRESH)
            assertEquals(AssistantMessage.Resource(R.string.assistant_restaurants_refreshing), awaitItem().message)
        }
    }
}
