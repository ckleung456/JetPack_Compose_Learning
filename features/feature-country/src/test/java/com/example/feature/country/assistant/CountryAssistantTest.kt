package com.example.feature.country.assistant

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.feature.country.FakeCountryApis
import com.example.feature.country.api.CountryAssistantContract
import com.example.feature.country.api.CountryRequest
import com.example.feature.country.MainDispatcherRule
import com.example.feature.country.R
import com.example.feature.country.country
import com.example.feature.country.model.domain.CountriesUIState
import com.example.feature.country.module.network.CountryRepository
import com.example.feature.country.ui.viewmodel.CountriesViewModel
import com.example.feature.country.usecase.GetCountriesUseCase
import com.example.feature.country.usecase.SearchCountriesUseCase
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

class CountryAssistantSkillTest {
    @Test
    fun `every function is described well enough to be found`() {
        val functions = CountryAssistantSkill().functions
        assertEquals(functions.size, functions.map { it.id }.toSet().size)
        functions.forEach { spec ->
            assertEquals(AppDestination.COUNTRIES, spec.destination)
            assertTrue("${spec.id} needs at least 4 examples", spec.examples.size >= 4)
        }
    }

    @Test
    fun `maps commands to requests`() {
        fun cmd(id: String, vararg args: Pair<String, String>) = AssistantCommand(id, AppDestination.COUNTRIES, args.toMap())
        val s = CountryAssistantContract
        assertEquals(CountryRequest.Search("ca"), CountryRequest.from(cmd(s.SEARCH, s.PARAM_QUERY to "ca")))
        assertEquals(CountryRequest.ClearSearch, CountryRequest.from(cmd(s.CLEAR_SEARCH)))
        assertEquals(CountryRequest.Open("Japan"), CountryRequest.from(cmd(s.OPEN, s.PARAM_NAME to "Japan")))
        assertNull(CountryRequest.from(cmd(s.OPEN)))
        assertNull(CountryRequest.from(cmd("other")))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CountriesViewModelAssistantTest {
    @get:Rule
    val mainRule = MainDispatcherRule()

    private val bus = AssistantCommandBus()
    private val apis = FakeCountryApis(
        countries = listOf(
            country(name = "Japan", code = "JP", capital = "Tokyo"),
            country(name = "Canada", code = "CA", capital = "Ottawa"),
            country(name = "Cambodia", code = "KH", capital = "Phnom Penh"),
        )
    )

    private fun viewModel() = CountriesViewModel(
        savedStateHandle = SavedStateHandle(),
        getCountriesUseCase = GetCountriesUseCase(CountryRepository(apis)),
        searchCountriesUseCase = SearchCountriesUseCase(),
        observeAssistantCommandsUseCase = ObserveAssistantCommandsUseCase(bus),
        reportAssistantOutcomeUseCase = ReportAssistantOutcomeUseCase(bus)
    )

    /** Subscribes like the screen does and waits for the list (the repository hops to Dispatchers.IO). */
    private suspend fun TestScope.loaded(): CountriesViewModel {
        val vm = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        vm.uiState.first { it is UIState.Success }
        return vm
    }

    private suspend fun CountriesViewModel.awaitState(predicate: (CountriesUIState) -> Boolean): CountriesUIState =
        (uiState.first { it is UIState.Success && predicate(it.data) } as UIState.Success).data

    private fun send(functionId: String, vararg args: Pair<String, String>) =
        AssistantCommand(functionId, AppDestination.COUNTRIES, args.toMap()).also(bus::dispatch)

    private val s = CountryAssistantContract

    @Test
    fun `search opens the search bar with the query`() = runTest {
        val vm = loaded()
        bus.outcomes.test {
            val command = send(s.SEARCH, s.PARAM_QUERY to "ca")
            val outcome = awaitItem()
            assertEquals(command.id, outcome.commandId)
            assertEquals(AssistantMessage.Resource(R.string.assistant_country_searched, listOf("ca")), outcome.message)
        }
        val state = vm.awaitState { it.searchState.isActive && it.searchState.query == "ca" }
        assertTrue(state.searchState.isActive)
    }

    @Test
    fun `clear search shows every country again`() = runTest {
        val vm = loaded()
        bus.outcomes.test {
            send(s.SEARCH, s.PARAM_QUERY to "ca")
            awaitItem()
            send(s.CLEAR_SEARCH)
            assertEquals(AssistantOutcomeStatus.SUCCESS, awaitItem().status)
        }
        vm.awaitState { !it.searchState.isActive && it.searchState.query.isEmpty() }
    }

    @Test
    fun `opens a country by name, code or capital`() = runTest {
        val vm = loaded()
        vm.selectedCountry.test {
            send(s.OPEN, s.PARAM_NAME to "canda")
            assertEquals("Canada", awaitItem()?.name)
            send(s.OPEN, s.PARAM_NAME to "JP")
            assertEquals("Japan", awaitItem()?.name)
            send(s.OPEN, s.PARAM_NAME to "phnom penh")
            assertEquals("Cambodia", awaitItem()?.name)
        }
    }

    @Test
    fun `reports a country it cannot find`() = runTest {
        loaded()
        bus.outcomes.test {
            send(s.OPEN, s.PARAM_NAME to "Atlantis")
            val outcome = awaitItem()
            assertEquals(AssistantOutcomeStatus.NOT_FOUND, outcome.status)
            assertEquals(AssistantMessage.Resource(R.string.assistant_country_not_found, listOf("Atlantis")), outcome.message)
        }
    }
}
