package com.example.feature.country.ui.countries

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantOutcome
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.domain.assistant.outcome
import com.example.domain.assistant.success
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.country.R
import com.example.feature.country.api.CountryRequest
import com.example.feature.country.model.domain.CountriesUIState
import com.example.feature.country.model.domain.CountryItem
import com.example.feature.country.model.domain.CountryUi
import com.example.feature.country.model.domain.SearchInput
import com.example.feature.country.model.domain.SearchState
import com.example.feature.country.usecase.GetCountriesUseCase
import com.example.feature.country.usecase.SearchCountriesUseCase
import com.example.presentation.model.UIState
import com.example.presentation.model.toUiError
import com.example.shared.lib.assistant.ObserveAssistantCommandsUseCase
import com.example.shared.lib.assistant.ReportAssistantOutcomeUseCase
import com.example.shared.lib.text.FuzzyMatcher
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

@OptIn(FlowPreview::class)
@HiltViewModel
class CountriesViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val getCountriesUseCase: GetCountriesUseCase,
    private val searchCountriesUseCase: SearchCountriesUseCase,
    private val observeAssistantCommandsUseCase: ObserveAssistantCommandsUseCase,
    private val reportAssistantOutcomeUseCase: ReportAssistantOutcomeUseCase
) : ViewModel() {
    companion object {
        private const val TAG = "GetCountriesViewModel"
        private const val ARGUMENT_COUNTRIES = "$TAG.COUNTRIES"

        private const val SEARCH_DEBOUNCE_MILLIS = 300L

        /** How long an assistant command that needs the list waits for it to load. */
        internal const val ASSISTANT_LOAD_WAIT_MILLIS = 12_000L
    }

    private val _countries: List<CountryItem>
        get() = savedStateHandle.get<List<CountryItem>>(ARGUMENT_COUNTRIES).orEmpty()

    private val _uiState = MutableStateFlow<UIState<CountriesUIState>>(UIState.Loading)
    val uiState = _uiState
        .onStart {
            if (_countries.isEmpty()) {
                getCountries()
            } else {
                viewModelScope.launch {
                    _uiState.update {
                        UIState.Success(
                            data = CountriesUIState(
                                countries = _countries.toPersistentList(),
                                searchState = SearchState()
                            )
                        )
                    }
                }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UIState.Default
        )

    private val _selectedCountry = Channel<CountryUi>(Channel.BUFFERED)
    val selectedCountry: Flow<CountryUi?> = _selectedCountry.receiveAsFlow()

    private val _searchQuery = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            _searchQuery
                .filterNotNull()
                .distinctUntilChanged()
                .debounce(SEARCH_DEBOUNCE_MILLIS.milliseconds)
                .collectLatest { query -> runSearch(query = query) }
        }
        observeAssistantCommands()
    }

    fun getCountries() {
        viewModelScope.launch {
            getCountriesUseCase.invoke(
                input = Unit
            ).collect { state ->
                launch {
                    when (state) {
                        is UseCaseOutputWithStatus.Progress -> _uiState.update {
                            UIState.Loading
                        }

                        is UseCaseOutputWithStatus.Success -> {
                            savedStateHandle[ARGUMENT_COUNTRIES] = state.result
                            _uiState.update {
                                UIState.Success(
                                    data = CountriesUIState(
                                        countries = state.result.toPersistentList(),
                                        searchState = SearchState()
                                    )
                                )
                            }
                        }

                        is UseCaseOutputWithStatus.Failed -> _uiState.update {
                            state.error.toUiError()
                        }
                    }
                }
            }
        }
    }

    fun onSelectedCountry(country: CountryUi) {
        viewModelScope.launch {
            _selectedCountry.send(country)
        }
    }

    fun triggerSearch() {
        viewModelScope.launch {
            _uiState.update { currentState ->
                if (currentState is UIState.Success) {
                    currentState.copy(
                        data = currentState.data.copy(
                            searchState = currentState.data.searchState.copy(
                                isActive = !currentState.data.searchState.isActive
                            )
                        )
                    )
                } else currentState
            }
        }
    }

    fun updateSearchQuery(query: String) {
        viewModelScope.launch {
            _uiState.update { currentState ->
                if (currentState is UIState.Success) {
                    currentState.copy(
                        data = currentState.data.copy(
                            searchState = currentState.data.searchState.copy(query = query)
                        )
                    )
                } else currentState
            }
            _searchQuery.update { query }
        }
    }

    fun clearSearchQuery() {
        viewModelScope.launch {
            _searchQuery.value = ""
            _uiState.update { currentState ->
                if (currentState is UIState.Success) {
                    currentState.copy(
                        data = currentState.data.copy(
                            countries = _countries.toPersistentList(),
                            searchState = SearchState()
                        )
                    )
                } else currentState
            }
        }
    }

    private suspend fun runSearch(query: String) {
        searchCountriesUseCase(
            input = SearchInput(
                query = query,
                countries = _countries
            )
        ).collect { output ->
            when (output) {
                is UseCaseOutputWithStatus.Progress -> Unit
                is UseCaseOutputWithStatus.Success -> _uiState.update { current ->
                    if (current is UIState.Success) {
                        UIState.Success(
                            data = current.data.copy(
                                countries = output.result,
                                searchState = current.data.searchState.copy(query = query)
                            )
                        )
                    } else {
                        current
                    }
                }

                is UseCaseOutputWithStatus.Failed -> Unit
            }
        }
    }

    private fun observeAssistantCommands() {
        observeAssistantCommandsUseCase(AppDestination.COUNTRIES)
            .onEach { command ->
                viewModelScope.launch { reportAssistantOutcomeUseCase(handleAssistantCommand(command)) }
            }
            .launchIn(viewModelScope)
    }

    private suspend fun handleAssistantCommand(command: AssistantCommand): AssistantOutcome {
        val request = CountryRequest.from(command)
            ?: return command.outcome(AssistantOutcomeStatus.INVALID_ARGUMENT)
        // Searching and opening both need the list; the screen starts loading it when it appears.
        val loaded = withTimeoutOrNull(ASSISTANT_LOAD_WAIT_MILLIS.milliseconds) {
            _uiState.first { it is UIState.Success || it is UIState.Error }
        }
        if (loaded !is UIState.Success) {
            return command.outcome(
                AssistantOutcomeStatus.FAILED,
                R.string.assistant_country_load_failed
            )
        }
        return when (request) {
            is CountryRequest.Search -> {
                if (!loaded.data.searchState.isActive) triggerSearch()
                updateSearchQuery(request.query)
                command.success(R.string.assistant_country_searched, request.query)
            }

            CountryRequest.ClearSearch -> {
                clearSearchQuery()
                command.success(R.string.assistant_country_search_cleared)
            }

            is CountryRequest.Open -> {
                val countries =
                    _countries.filterIsInstance<CountryItem.CountryInfo>().map { it.country }
                val found = FuzzyMatcher.find(request.name, countries) {
                    listOf(
                        it.name,
                        it.code,
                        it.capital
                    )
                }
                val match = found.match
                when {
                    match != null -> {
                        onSelectedCountry(match)
                        command.success(R.string.assistant_country_opened, match.name.orEmpty())
                    }

                    found.alternatives.isEmpty() ->
                        command.outcome(
                            AssistantOutcomeStatus.NOT_FOUND,
                            R.string.assistant_country_not_found,
                            request.name
                        )

                    else -> command.outcome(
                        AssistantOutcomeStatus.NOT_FOUND,
                        R.string.assistant_country_not_found_suggest,
                        request.name,
                        found.alternatives.joinToString(" / ") { it.name.orEmpty() }
                    )
                }
            }
        }
    }
}