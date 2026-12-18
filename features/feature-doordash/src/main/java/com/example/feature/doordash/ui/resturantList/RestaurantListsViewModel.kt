package com.example.feature.doordash.ui.resturantList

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
import com.example.feature.doordash.R
import com.example.feature.doordash.api.DoordashRequest
import com.example.feature.doordash.model.domain.DoordashDefaults
import com.example.feature.doordash.model.domain.LikedStatus
import com.example.feature.doordash.model.domain.RestaurantDataModel
import com.example.feature.doordash.model.domain.usecase.GetNearByRestaurantInput
import com.example.feature.doordash.model.domain.usecase.LikeRestaurantUseCaseInput
import com.example.feature.doordash.usecase.GetNearByRestaurantsUseCase
import com.example.feature.doordash.usecase.LikeRestaurantUseCase
import com.example.presentation.model.UIState
import com.example.presentation.model.toUiError
import com.example.shared.lib.assistant.ObserveAssistantCommandsUseCase
import com.example.shared.lib.assistant.ReportAssistantOutcomeUseCase
import com.example.shared.lib.text.FuzzyMatcher
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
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

@HiltViewModel
class RestaurantListsViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val getRestaurantListUseCase: GetNearByRestaurantsUseCase,
    private val likeRestaurantUseCase: LikeRestaurantUseCase,
    private val observeAssistantCommandsUseCase: ObserveAssistantCommandsUseCase,
    private val reportAssistantOutcomeUseCase: ReportAssistantOutcomeUseCase
) : ViewModel() {
    companion object {
        /** How long an assistant command that needs the list waits for it to load. */
        internal const val ASSISTANT_LOAD_WAIT_MILLIS = 12_000L
    }

    private var hasLoaded = false

    private val _uiState =
        MutableStateFlow<UIState<List<Pair<RestaurantDataModel, LikedStatus>>>>(UIState.Loading)
    val uiState = _uiState
        .onStart {
            if (!hasLoaded) {
                hasLoaded = true
                getRestaurants()
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UIState.Loading
        )

    private val _selectedRestaurant = Channel<Long>(Channel.BUFFERED)
    val selectedRestaurant: Flow<Long> = _selectedRestaurant.receiveAsFlow()

    init {
        // After the properties above: a waiting command is handled straight away and uses them.
        observeAssistantCommands()
    }


    // TODO: should call this using map geo point
    fun getRestaurants(
        lat: Float = DoordashDefaults.LAT,
        lng: Float = DoordashDefaults.LNG
    ) {
        viewModelScope.launch {
            getRestaurantListUseCase(
                input = GetNearByRestaurantInput(
                    lat = lat,
                    lng = lng
                )
            ).collect { state ->
                when (state) {
                    is UseCaseOutputWithStatus.Progress -> _uiState.update { UIState.Loading }
                    is UseCaseOutputWithStatus.Success -> _uiState.update {
                        UIState.Success(data = state.result)
                    }
                    is UseCaseOutputWithStatus.Failed -> _uiState.update {
                        state.error.toUiError()
                    }
                }
            }
        }
    }

    private fun observeAssistantCommands() {
        observeAssistantCommandsUseCase(AppDestination.DOORDASH)
            .onEach { command ->
                viewModelScope.launch { reportAssistantOutcomeUseCase(handleAssistantCommand(command)) }
            }
            .launchIn(viewModelScope)
    }

    private suspend fun handleAssistantCommand(command: AssistantCommand): AssistantOutcome {
        val request = DoordashRequest.from(command)
            ?: return command.outcome(AssistantOutcomeStatus.INVALID_ARGUMENT)
        if (request == DoordashRequest.Refresh) {
            hasLoaded = true
            getRestaurants()
            return command.success(R.string.assistant_restaurants_refreshing)
        }
        val name = when (request) {
            is DoordashRequest.Open -> request.name
            is DoordashRequest.SetLiked -> request.name
            DoordashRequest.Refresh -> error("handled above")
        }
        // The screen starts loading the list when it appears.
        val loaded = withTimeoutOrNull(ASSISTANT_LOAD_WAIT_MILLIS.milliseconds) {
            _uiState.first { it is UIState.Success || it is UIState.Error }
        }
        val restaurants = (loaded as? UIState.Success)?.data
            ?: return command.outcome(AssistantOutcomeStatus.FAILED, R.string.assistant_restaurants_load_failed)
        val found = FuzzyMatcher.find(name, restaurants) { listOf(it.first.name) }
        val (restaurant, status) = found.match ?: return if (found.alternatives.isEmpty()) {
            command.outcome(AssistantOutcomeStatus.NOT_FOUND, R.string.assistant_restaurant_not_found, name)
        } else {
            command.outcome(
                AssistantOutcomeStatus.NOT_FOUND, R.string.assistant_restaurant_not_found_suggest,
                name, found.alternatives.joinToString(" / ") { it.first.name.orEmpty() }
            )
        }
        val restaurantName = restaurant.name.orEmpty()
        return when (request) {
            is DoordashRequest.SetLiked -> {
                val isLiked = status == LikedStatus.LIKED
                if (isLiked == request.liked) {
                    command.success(
                        if (isLiked) R.string.assistant_restaurant_already_liked else R.string.assistant_restaurant_already_unliked,
                        restaurantName
                    )
                } else {
                    // The use case toggles from the current status.
                    likedRestaurant(restaurantId = restaurant.id, likedStatus = status).join()
                    command.success(
                        if (request.liked) R.string.assistant_restaurant_liked else R.string.assistant_restaurant_unliked,
                        restaurantName
                    )
                }
            }
            else -> {
                onSelectedRestaurant(restaurant.id)
                command.success(R.string.assistant_restaurant_opened, restaurantName)
            }
        }
    }

    fun onSelectedRestaurant(restaurantId: Long) {
        viewModelScope.launch {
            _selectedRestaurant.send(restaurantId)
        }
    }

    fun likedRestaurant(
        restaurantId: Long,
        likedStatus: LikedStatus
    ) = viewModelScope.launch {
        likeRestaurantUseCase.invoke(
            input = LikeRestaurantUseCaseInput(
                restaurantId = restaurantId,
                status = likedStatus
            )
        ).collect { state ->
            if (state is UseCaseOutputWithStatus.Success && uiState.value is UIState.Success) {
                val currentData = (uiState.value as UIState.Success<List<Pair<RestaurantDataModel, LikedStatus>>>)
                _uiState.update {
                    UIState.Success(
                        data = currentData.data.map {
                            if (it.first.id == restaurantId) {
                                it.copy(second = state.result)
                            } else {
                                it
                            }
                        }
                    )
                }
            }
        }
    }
}