package com.example.feature.business.assistant

import androidx.lifecycle.SavedStateHandle
import com.example.domain.Result
import com.example.feature.business.FakeBusinessRemoteRepository
import com.example.feature.business.FakeLocationAddressProvider
import com.example.feature.business.MainDispatcherRule
import com.example.feature.business.api.BusinessCategoryChoice
import com.example.feature.business.api.BusinessSearchResult
import com.example.feature.business.business
import com.example.feature.business.fakeBusinessLocalRepository
import com.example.feature.business.model.domain.BusinessListAction
import com.example.feature.business.model.domain.BusinessListState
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class BusinessQueriesImplTest {
    @get:Rule
    val mainRule = MainDispatcherRule()

    private val repository = FakeBusinessRemoteRepository(
        pizza = listOf(business(id = "p1", name = "Tony's Pizza"), business(id = "p2", name = "Golden Boy Pizza")),
        beer = listOf(business(id = "b1", name = "Zeitgeist"), business(id = "p1", name = "Tony's Pizza")),
    )
    private val localRepository = fakeBusinessLocalRepository()
    private val queries = BusinessQueriesImpl(repository, localRepository)

    private suspend fun find(query: String = "", category: BusinessCategoryChoice = BusinessCategoryChoice.ALL) =
        (queries.findBusinesses(query, category) as Result.Success<BusinessSearchResult>).data

    @Test
    fun `loads for the current address when nothing is cached, then reuses it`() = runTest {
        val result = find()
        assertEquals(BusinessListState.DEFAULT_ADDRESS, result.searchAddress)
        assertEquals(listOf("Golden Boy Pizza", "Tony's Pizza", "Zeitgeist"), result.businesses.map { it.name })
        assertEquals(listOf(BusinessListState.DEFAULT_ADDRESS), repository.requestedLocations)

        find("tony")
        assertEquals("cached results are reused", 1, repository.requestedLocations.size)
    }

    @Test
    fun `filters by name and category and reports likes`() = runTest {
        localRepository.toggleBusinessLiked("b1")
        assertEquals(listOf("Golden Boy Pizza", "Tony's Pizza"), find("PIZZA").businesses.map { it.name })
        val beer = find(category = BusinessCategoryChoice.BEER).businesses
        assertEquals(listOf("Tony's Pizza", "Zeitgeist"), beer.map { it.name })
        assertTrue(beer.single { it.id == "b1" }.isLiked)
        assertTrue(beer.all { it.category == BusinessCategoryChoice.BEER })
    }

    @Test
    fun `follows the address the screen is on`() = runTest {
        repository.pizzaByLocation["1 Market St"] = listOf(business(id = "m1", name = "Market Pizza"))
        localRepository.setAddress("1 Market St")
        val result = find(category = BusinessCategoryChoice.PIZZA)
        assertEquals("1 Market St", result.searchAddress)
        assertEquals(listOf("Market Pizza"), result.businesses.map { it.name })
    }

    @Test
    fun `fails only when nothing loads`() = runTest {
        repository.pizzaError = IOException("down")
        repository.beerError = IOException("down")
        assertTrue(queries.findBusinesses() is Result.Error)
    }

    @Test
    fun `the screen fills the cache, so queries see what it loaded without fetching`() = runTest {
        val vm = BusinessesViewModel(
            savedStateHandle = SavedStateHandle(),
            searchPizzaAndBeerUseCase = SearchPizzaAndBeerUseCase(repository, localRepository),
            buildBusinessSectionsUseCase = BuildBusinessSectionsUseCase(),
            getCurrentAddressUseCase = GetCurrentAddressUseCase(FakeLocationAddressProvider()),
            observeLikedBusinessIdsUseCase = ObserveLikedBusinessIdsUseCase(localRepository),
            toggleBusinessLikeUseCase = ToggleBusinessLikeUseCase(localRepository),
            observeAssistantCommandsUseCase = ObserveAssistantCommandsUseCase(AssistantCommandBus()),
            reportAssistantOutcomeUseCase = ReportAssistantOutcomeUseCase(AssistantCommandBus())
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        assertNotNull(localRepository.resultsFor(BusinessListState.DEFAULT_ADDRESS))

        val requests = repository.requestedLocations.size
        assertEquals(3, find().businesses.size)
        assertEquals(requests, repository.requestedLocations.size)

        vm.onAction(BusinessListAction.OnAddressClick)
        vm.onAction(BusinessListAction.OnChooseEnterAddress)
        vm.onAction(BusinessListAction.OnAddressTextChange("1 Market St"))
        vm.onAction(BusinessListAction.OnAddressConfirm)
        assertEquals("1 Market St", localRepository.address.value)
    }
}
