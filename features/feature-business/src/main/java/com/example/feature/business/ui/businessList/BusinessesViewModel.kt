package com.example.feature.business.ui.businessList

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.domain.Error
import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantOutcome
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.domain.assistant.outcome
import com.example.domain.assistant.success
import com.example.domain.location.LocationError
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.business.R
import com.example.feature.business.api.BusinessCategoryChoice
import com.example.feature.business.api.BusinessRequest
import com.example.feature.business.model.domain.AddressDialogUi
import com.example.feature.business.model.domain.BuildBusinessSectionsInput
import com.example.feature.business.model.domain.BusinessCategory
import com.example.feature.business.model.domain.BusinessFilter
import com.example.feature.business.model.domain.BusinessListAction
import com.example.feature.business.model.domain.BusinessListEvent
import com.example.feature.business.model.domain.BusinessListState
import com.example.feature.business.model.domain.BusinessSectionUi
import com.example.feature.business.model.domain.BusinessUi
import com.example.feature.business.model.domain.NearByBusinessesUi
import com.example.feature.business.usecase.BuildBusinessSectionsUseCase
import com.example.feature.business.usecase.GetCurrentAddressUseCase
import com.example.feature.business.usecase.ObserveLikedBusinessIdsUseCase
import com.example.feature.business.usecase.SearchPizzaAndBeerUseCase
import com.example.feature.business.usecase.ToggleBusinessLikeUseCase
import com.example.presentation.model.UIState
import com.example.presentation.model.toUiError
import com.example.shared.lib.assistant.ObserveAssistantCommandsUseCase
import com.example.shared.lib.assistant.ReportAssistantOutcomeUseCase
import com.example.shared.lib.text.FuzzyMatcher
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

@OptIn(FlowPreview::class)
@HiltViewModel
class BusinessesViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val searchPizzaAndBeerUseCase: SearchPizzaAndBeerUseCase,
    private val buildBusinessSectionsUseCase: BuildBusinessSectionsUseCase,
    private val getCurrentAddressUseCase: GetCurrentAddressUseCase,
    private val observeLikedBusinessIdsUseCase: ObserveLikedBusinessIdsUseCase,
    private val toggleBusinessLikeUseCase: ToggleBusinessLikeUseCase,
    private val observeAssistantCommandsUseCase: ObserveAssistantCommandsUseCase,
    private val reportAssistantOutcomeUseCase: ReportAssistantOutcomeUseCase
) : ViewModel() {
    companion object {
        private const val TAG = "BusinessesViewModel"
        private const val SEARCH_DEBOUNCE_MILLIS = 300L

        /** How long an assistant command that needs the list waits for it to load. */
        internal const val ASSISTANT_LOAD_WAIT_MILLIS = 12_000L

        /** How many names a find reply lists before "…"; the count covers the rest. */
        internal const val FIND_REPLY_MAX_NAMES = 5
        private const val ARGUMENT_ADDRESS = "$TAG.address"
        private const val ARGUMENT_QUERY = "$TAG.query"
    }

    private val _uiState = MutableStateFlow<BusinessListState>(
        BusinessListState(
            address = savedStateHandle[ARGUMENT_ADDRESS] ?: BusinessListState.DEFAULT_ADDRESS,
            searchQuery = savedStateHandle[ARGUMENT_QUERY] ?: ""
        )
    )
    val uiState = _uiState
        .onStart {
            if (!hasLoaded && loadJob?.isActive != true) {
                loadBusinesses(isRefreshing = false)
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = BusinessListState(
                address = savedStateHandle[ARGUMENT_ADDRESS] ?: BusinessListState.DEFAULT_ADDRESS
            )
        )

    private val _events = Channel<BusinessListEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private val nearByBusinesses = MutableStateFlow<NearByBusinessesUi?>(null)
    private var loadJob: Job? = null
    private var locateJob: Job? = null
    private var hasLoaded = false

    init {
        observeSections()
        observeAssistantCommands()
    }

    fun onAction(action: BusinessListAction) {
        when (action) {
            is BusinessListAction.OnBusinessSelected -> sendEvent(
                BusinessListEvent.NavigateToDetail(id = action.id)
            )

            is BusinessListAction.ShowSnackbar -> sendEvent(
                BusinessListEvent.ShowSnackbar(
                    message = action.message,
                    messageId = action.messageId
                )
            )

            is BusinessListAction.OnFilterSelect -> _uiState.update {
                it.copy(filter = action.filter)
            }

            is BusinessListAction.OnRefresh -> loadBusinesses(isRefreshing = true)
            is BusinessListAction.OnRetry -> loadBusinesses(isRefreshing = false)
            is BusinessListAction.OnSearchQueryUpdate -> updateSearchQuery(query = action.query)
            is BusinessListAction.OnLocationPermissionResult -> onLocationPermissionResult(granted = action.granted)
            BusinessListAction.OnAddressClick -> showDialog(dialogUi = AddressDialogUi.ChooseSource)
            BusinessListAction.OnAddressConfirm -> onAddressConfirm()
            is BusinessListAction.OnAddressTextChange -> onAddressChange(address = action.address)
            BusinessListAction.OnChooseEnterAddress -> showDialog(
                dialogUi = AddressDialogUi.EnterAddress(
                    address = _uiState.value.address
                )
            )

            BusinessListAction.OnChooseUseLocation -> {
                showDialog(dialogUi = AddressDialogUi.Hidden)
                sendEvent(event = BusinessListEvent.RequestLocationPermission)
            }

            BusinessListAction.OnDialogDismiss -> showDialog(dialogUi = AddressDialogUi.Hidden)
            is BusinessListAction.OnBusinessLikeClick -> onBusinessLikeClick(businessId = action.businessUi.id)
        }
    }

    fun loadBusinesses(isRefreshing: Boolean) {
        val address = _uiState.value.address
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            searchPizzaAndBeerUseCase(input = address).collect { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Progress -> onLoadStarted(isRefreshing = isRefreshing)
                    is UseCaseOutputWithStatus.Success -> onLoadSucceeded(result = output.result)
                    is UseCaseOutputWithStatus.Failed -> onLoadFailed(
                        error = output.error,
                        isRefreshing
                    )
                }
            }
        }
    }

    private fun onBusinessLikeClick(businessId: String) {
        viewModelScope.launch {
            toggleBusinessLikeUseCase(input = businessId).collect { status ->
                if (status is UseCaseOutputWithStatus.Failed) {
                    sendEvent(BusinessListEvent.ShowSnackbar(message = status.error.toUiError().message.ifBlank { null }))
                }
            }
        }
    }

    private fun onLocationPermissionResult(granted: Boolean) {
        if (!granted) {
            sendEvent(BusinessListEvent.ShowLocationPermissionDenied)
            return
        }
        locateJob?.cancel()
        locateJob = viewModelScope.launch {
            getCurrentAddressUseCase(input = Unit).collect { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Progress -> _uiState.update {
                        it.copy(isLocatingAddress = true)
                    }

                    is UseCaseOutputWithStatus.Success -> updateAddress(address = output.result)
                    is UseCaseOutputWithStatus.Failed -> onLocateFailed(error = output.error)
                }
            }
        }
    }

    private fun showDialog(dialogUi: AddressDialogUi) {
        _uiState.update { it.copy(addressDialogUi = dialogUi) }
    }

    private fun onAddressChange(address: String) {
        if (_uiState.value.addressDialogUi is AddressDialogUi.EnterAddress) {
            showDialog(dialogUi = AddressDialogUi.EnterAddress(address = address))
        }
    }

    private fun onAddressConfirm() {
        val address =
            (_uiState.value.addressDialogUi as? AddressDialogUi.EnterAddress)?.address?.trim()
        if (address.isNullOrBlank()) return
        showDialog(AddressDialogUi.Hidden)
        updateAddress(address = address)
    }

    private fun updateSearchQuery(query: String) {
        savedStateHandle[ARGUMENT_QUERY] = query
        _uiState.update {
            it.copy(searchQuery = query)
        }
    }

    private fun onLoadStarted(isRefreshing: Boolean) {
        if (isRefreshing && _uiState.value.content is UIState.Success) {
            _uiState.update { it.copy(isRefreshing = true) }
        } else {
            nearByBusinesses.update { null }
            _uiState.update {
                it.copy(content = UIState.Loading, isRefreshing = false)
            }
        }
    }

    private fun onLoadSucceeded(result: NearByBusinessesUi) {
        _uiState.update { it.copy(isRefreshing = false) }
        nearByBusinesses.value = result
        hasLoaded = true
        result.failedCategories.forEach { category ->
            val message = when (category) {
                BusinessCategory.PIZZA -> R.string.partial_failure_pizza
                BusinessCategory.BEER -> R.string.partial_failure_beer
            }
            sendEvent(event = BusinessListEvent.ShowSnackbar(messageId = message))
        }
    }

    private fun onLoadFailed(error: Error, isRefreshing: Boolean) {
        val uiError = error.toUiError()
        if (isRefreshing && _uiState.value.content is UIState.Success) {
            _uiState.update { it.copy(isRefreshing = false) }
            sendEvent(BusinessListEvent.ShowSnackbar(message = uiError.message.ifBlank { null }))
        } else {
            nearByBusinesses.update { null }
            _uiState.update { it.copy(isRefreshing = false, content = uiError) }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeSections() {
        combine(
            nearByBusinesses.filterNotNull(),
            _uiState.map { it.filter }.distinctUntilChanged(),
            debounceQuery(),
            observeLikedBusinessIds()
        ) { businesses, filter, searchQuery, likedBusinessIds ->
            BuildBusinessSectionsInput(
                businesses = businesses,
                filter = filter,
                searchQuery = searchQuery,
                likedBusinessIds = likedBusinessIds
            )
        }
            .flatMapLatest { input -> buildBusinessSectionsUseCase(input = input) }
            .onEach(::onSectionsOutput)
            .launchIn(viewModelScope)
    }

    private fun updateAddress(address: String) {
        savedStateHandle[ARGUMENT_ADDRESS] = address
        _uiState.update {
            it.copy(
                isLocatingAddress = false,
                address = address,
            )
        }
        loadBusinesses(isRefreshing = false)
    }

    private fun onLocateFailed(error: Error) {
        _uiState.update { it.copy(isLocatingAddress = false) }
        val messageId = when (error as? LocationError ?: LocationError.UNAVAILABLE) {
            LocationError.PERMISSION_DENIED -> {
                sendEvent(BusinessListEvent.ShowLocationPermissionDenied)
                return
            }

            LocationError.LOCATION_DISABLED -> R.string.location_error_disabled
            LocationError.UNAVAILABLE -> R.string.location_error_unavailable
            LocationError.GEOCODER_FAILED -> R.string.location_error_geocoder
        }
        sendEvent(BusinessListEvent.ShowSnackbar(messageId = messageId))
    }

    private fun observeLikedBusinessIds(): Flow<Set<String>> =
        observeLikedBusinessIdsUseCase(input = Unit)
            .filterIsInstance<UseCaseOutputWithStatus.Success<Set<String>>>()
            .map { it.result }
            .distinctUntilChanged()

    private fun debounceQuery(): Flow<String> {
        val query = _uiState.map { it.searchQuery }.distinctUntilChanged()
        return merge(
            query.take(1),
            query.drop(1).debounce { if (it.isBlank()) 0L else SEARCH_DEBOUNCE_MILLIS }
        ).distinctUntilChanged()
    }

    private fun onSectionsOutput(output: UseCaseOutputWithStatus<ImmutableList<BusinessSectionUi>>) {
        when (output) {
            is UseCaseOutputWithStatus.Progress -> Unit
            is UseCaseOutputWithStatus.Success -> _uiState.update {
                it.copy(content = UIState.Success(data = output.result))
            }

            is UseCaseOutputWithStatus.Failed -> _uiState.update {
                it.copy(content = output.error.toUiError())
            }
        }
    }

    /** Runs assistant commands meant for Business through the same actions the screen sends. */
    private fun observeAssistantCommands() {
        observeAssistantCommandsUseCase(AppDestination.BUSINESS)
            .onEach { command ->
                viewModelScope.launch { reportAssistantOutcomeUseCase(handleAssistantCommand(command)) }
            }
            .launchIn(viewModelScope)
    }

    private suspend fun handleAssistantCommand(command: AssistantCommand): AssistantOutcome =
        with(command) {
            val request = BusinessRequest.from(command)
                ?: return outcome(AssistantOutcomeStatus.INVALID_ARGUMENT)
            when (request) {
                is BusinessRequest.Find -> find(command = command, request = request)
                is BusinessRequest.Search -> {
                    onAction(BusinessListAction.OnFilterSelect(BusinessFilter.ALL))
                    onAction(BusinessListAction.OnSearchQueryUpdate(request.query))
                    success(R.string.assistant_business_searched, request.query)
                }

                is BusinessRequest.Filter -> {
                    val message = when (request.category) {
                        BusinessCategoryChoice.ALL -> R.string.assistant_business_filtered_all
                        BusinessCategoryChoice.PIZZA -> R.string.assistant_business_filtered_pizza
                        BusinessCategoryChoice.BEER -> R.string.assistant_business_filtered_beer
                    }
                    onAction(BusinessListAction.OnFilterSelect(request.category.toFilter()))
                    success(message)
                }

                is BusinessRequest.SetAddress -> {
                    showDialog(AddressDialogUi.Hidden)
                    updateAddress(address = request.address)
                    success(R.string.assistant_business_address_set, request.address)
                }

                BusinessRequest.UseCurrentLocation -> {
                    onAction(BusinessListAction.OnChooseUseLocation)
                    success(R.string.assistant_business_locating)
                }

                BusinessRequest.Refresh -> {
                    onAction(BusinessListAction.OnRefresh)
                    success(R.string.assistant_business_refreshing)
                }

                is BusinessRequest.Open, is BusinessRequest.SetLiked -> {
                    val name =
                        if (request is BusinessRequest.Open) request.name else (request as BusinessRequest.SetLiked).name
                    val businesses = awaitBusinesses()
                        ?: return outcome(
                            AssistantOutcomeStatus.FAILED,
                            R.string.assistant_business_load_failed
                        )
                    val found = FuzzyMatcher.find(
                        name,
                        (businesses.pizza + businesses.beer).distinctBy { it.id }) { listOf(it.name) }
                    val match = found.match ?: return if (found.alternatives.isEmpty()) {
                        outcome(
                            AssistantOutcomeStatus.NOT_FOUND,
                            R.string.assistant_business_not_found,
                            name
                        )
                    } else {
                        outcome(
                            AssistantOutcomeStatus.NOT_FOUND,
                            R.string.assistant_business_not_found_suggest,
                            name,
                            found.alternatives.joinToString(" / ") { it.name }
                        )
                    }
                    if (request is BusinessRequest.SetLiked) {
                        setLiked(command, match, request.liked)
                    } else {
                        onAction(BusinessListAction.OnBusinessSelected(match.id))
                        success(R.string.assistant_business_opened, match.name)
                    }
                }
            }
        }

    /**
     * Moves the search to the requested address (reloading only if it changed), applies the category and name, waits
     * for the list, and reports the matches the screen now shows.
     */
    private suspend fun find(
        command: AssistantCommand,
        request: BusinessRequest.Find
    ): AssistantOutcome {
        showDialog(AddressDialogUi.Hidden)
        if (request.address != _uiState.value.address) {
            nearByBusinesses.value =
                null // so the wait below is for the new address, not the old list
            updateAddress(address = request.address)
        }
        val filter = request.category.toFilter()
        onAction(BusinessListAction.OnFilterSelect(filter))
        onAction(BusinessListAction.OnSearchQueryUpdate(request.query))

        val businesses = awaitBusinesses()
            ?: return command.outcome(
                AssistantOutcomeStatus.FAILED,
                R.string.assistant_business_load_failed
            )
        val input = BuildBusinessSectionsInput(
            businesses = businesses,
            filter = filter,
            searchQuery = request.query
        )
        var matches = emptyList<BusinessUi>()
        buildBusinessSectionsUseCase(input = input).collect { output ->
            when (output) {
                is UseCaseOutputWithStatus.Progress -> Unit
                is UseCaseOutputWithStatus.Success ->
                    matches = output.result.flatMap { it.businesses }.distinctBy { it.id }

                is UseCaseOutputWithStatus.Failed -> matches =
                    emptyList() // answered as "none found"
            }
        }
        if (matches.isEmpty()) return command.success(
            R.string.assistant_business_found_none,
            request.address
        )

        val names = matches.take(FIND_REPLY_MAX_NAMES).joinToString(", ") { it.name } +
                if (matches.size > FIND_REPLY_MAX_NAMES) ", …" else ""
        val message = when (request.category) {
            BusinessCategoryChoice.ALL -> if (request.query.isBlank()) R.string.assistant_business_found_all else R.string.assistant_business_found_all_query
            BusinessCategoryChoice.PIZZA -> if (request.query.isBlank()) R.string.assistant_business_found_pizza else R.string.assistant_business_found_pizza_query
            BusinessCategoryChoice.BEER -> if (request.query.isBlank()) R.string.assistant_business_found_beer else R.string.assistant_business_found_beer_query
        }
        return command.success(
            message,
            matches.size.toString(),
            request.address,
            names,
            request.query
        )
    }

    /** The screen's own filter for an API category; the two stay separate types. */
    private fun BusinessCategoryChoice.toFilter(): BusinessFilter = when (this) {
        BusinessCategoryChoice.ALL -> BusinessFilter.ALL
        BusinessCategoryChoice.PIZZA -> BusinessFilter.PIZZA
        BusinessCategoryChoice.BEER -> BusinessFilter.BEER
    }

    /** Toggles only when the like status differs from [liked], so "like X" twice keeps X liked. */
    private suspend fun setLiked(
        command: AssistantCommand,
        business: BusinessUi,
        liked: Boolean
    ): AssistantOutcome {
        val isLiked = business.id in observeLikedBusinessIds().first()
        if (isLiked == liked) {
            val already =
                if (liked) R.string.assistant_business_already_liked else R.string.assistant_business_already_unliked
            return command.success(already, business.name)
        }
        var outcome = command.outcome(AssistantOutcomeStatus.FAILED)
        toggleBusinessLikeUseCase(input = business.id).collect { output ->
            outcome = when (output) {
                is UseCaseOutputWithStatus.Progress -> outcome
                is UseCaseOutputWithStatus.Success -> command.success(
                    if (output.result) R.string.assistant_business_liked else R.string.assistant_business_unliked,
                    business.name
                )

                is UseCaseOutputWithStatus.Failed -> command.outcome(AssistantOutcomeStatus.FAILED)
            }
        }
        return outcome
    }

    /** The loaded businesses, starting a load if none is running; `null` if loading fails or takes too long. */
    private suspend fun awaitBusinesses(): NearByBusinessesUi? {
        nearByBusinesses.value?.let { return it }
        if (loadJob?.isActive != true) loadBusinesses(isRefreshing = false)
        return withTimeoutOrNull(ASSISTANT_LOAD_WAIT_MILLIS.milliseconds) {
            combine(
                nearByBusinesses,
                _uiState.map { it.content }) { businesses, content -> businesses to content }
                .first { (businesses, content) -> businesses != null || content is UIState.Error }
                .first
        }
    }

    private fun sendEvent(event: BusinessListEvent) {
        viewModelScope.launch { _events.send(event) }
    }
}