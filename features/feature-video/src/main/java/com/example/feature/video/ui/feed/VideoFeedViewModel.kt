package com.example.feature.video.ui.feed

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantOutcome
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.domain.assistant.outcome
import com.example.domain.assistant.success
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.video.R
import com.example.feature.video.api.VideoRequest
import com.example.feature.video.model.domain.ItemPlaybackState
import com.example.feature.video.model.domain.PlaybackEngineType
import com.example.feature.video.model.domain.Video
import com.example.feature.video.model.domain.VideoFeedAction
import com.example.feature.video.model.domain.VideoFeedEvent
import com.example.feature.video.model.domain.VideoFeedState
import com.example.feature.video.model.domain.VideoSettings
import com.example.feature.video.player.PlaybackEngineFactory
import com.example.feature.video.player.PreloadConfig
import com.example.feature.video.player.VideoPlaybackEngine
import com.example.feature.video.usecase.GetVideoFeedUseCase
import com.example.feature.video.usecase.ObserveVideoSettingsUseCase
import com.example.feature.video.usecase.SetAutoplayUseCase
import com.example.feature.video.usecase.SetPlaybackEngineUseCase
import com.example.network.connectivity.NetworkMonitor
import com.example.shared.lib.assistant.ObserveAssistantCommandsUseCase
import com.example.shared.lib.assistant.ReportAssistantOutcomeUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class VideoFeedViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    getVideoFeedUseCase: GetVideoFeedUseCase,
    private val observeVideoSettingsUseCase: ObserveVideoSettingsUseCase,
    private val setAutoplayUseCase: SetAutoplayUseCase,
    private val setPlaybackEngineUseCase: SetPlaybackEngineUseCase,
    private val engineFactory: PlaybackEngineFactory,
    private val networkMonitor: NetworkMonitor,
    preloadConfig: PreloadConfig,
    private val observeAssistantCommandsUseCase: ObserveAssistantCommandsUseCase,
    private val reportAssistantOutcomeUseCase: ReportAssistantOutcomeUseCase,
) : ViewModel() {
    companion object {
        private const val TAG = "VideoFeedViewModel"
        internal const val KEY_INDEX = "$TAG.index"
        internal const val KEY_POSITION = "$TAG.position"
    }

    private val restoredIndex: Int = savedStateHandle[KEY_INDEX] ?: 0

    /** Where to resume the current item once an engine holds it: after process death or an engine switch. */
    private var pendingSeek: Pair<Int, Long>? =
        savedStateHandle.get<Long>(KEY_POSITION)?.let { restoredIndex to it }

    val feed: Flow<PagingData<Video>> = getVideoFeedUseCase(restoredIndex).cachedIn(viewModelScope)

    private val _state = MutableStateFlow(
        VideoFeedState(
            currentIndex = restoredIndex,
            windowBehind = -preloadConfig.windowOffsets.first,
            windowAhead = preloadConfig.windowOffsets.last,
        )
    )
    private val engine = MutableStateFlow<VideoPlaybackEngine?>(null)

    val state: StateFlow<VideoFeedState> = combine(
        _state,
        engine.flatMapLatest { it?.playbackStates ?: flowOf(persistentMapOf()) },
    ) { state, playbackStates -> state.copy(playbackStates = playbackStates) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, _state.value)

    /** The player each page renders; kept out of [state] because players aren't immutable UI data. */
    val players: StateFlow<ImmutableMap<Int, Player>> = engine
        .flatMapLatest { it?.players ?: flowOf(persistentMapOf()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, persistentMapOf())

    private val _events = Channel<VideoFeedEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var window: Map<Int, Video> = emptyMap()
    private var hasSettled = false
    private var screenActive = false

    /** The pager is on the load-more page, past the last loaded video. */
    private var onLoadMorePage = false

    /** The first page settled before the saved autoplay setting was read; decide once it is. */
    private var decidePlaybackOnSettings = false

    init {
        observeSettings()
        observeNetwork()
        observeAssistantCommands()
    }

    override fun onCleared() {
        engine.value?.release()
        engine.value = null
        super.onCleared()
    }

    fun onAction(action: VideoFeedAction) {
        when (action) {
            is VideoFeedAction.PageSettled -> onPageSettled(action.index, action.window)
            VideoFeedAction.LoadMoreSettled -> {
                onLoadMorePage = true
                applyPlayback()
            }

            VideoFeedAction.TogglePlayPause -> {
                _state.update { it.copy(isPlaying = !it.isPlaying) }
                applyPlayback()
            }

            VideoFeedAction.ToggleAutoplay -> viewModelScope.launch {
                saveAutoplay(
                    !_state.value.autoplayEnabled,
                    applyToCurrent = false
                )
            }

            is VideoFeedAction.SetAutoplay -> viewModelScope.launch {
                saveAutoplay(
                    action.enabled,
                    applyToCurrent = false
                )
            }

            is VideoFeedAction.SelectEngine -> viewModelScope.launch { saveEngine(action.type) }
            VideoFeedAction.OpenSettings -> _state.update { it.copy(showSettings = true) }
            VideoFeedAction.CloseSettings -> _state.update { it.copy(showSettings = false) }
            is VideoFeedAction.Retry -> engine.value?.retry(action.index)
            VideoFeedAction.ScreenStarted -> {
                screenActive = true
                applyPlayback()
            }

            VideoFeedAction.ScreenStopped -> {
                screenActive = false
                engine.value?.let { savedStateHandle[KEY_POSITION] = it.currentPosition() }
                applyPlayback()
            }
        }
    }

    private fun onPageSettled(index: Int, items: Map<Int, Video>) {
        window = items
        onLoadMorePage = false
        val pageChanged = !hasSettled || index != _state.value.currentIndex
        if (pageChanged) {
            if (hasSettled) {
                pendingSeek = null
                savedStateHandle.remove<Long>(KEY_POSITION)
            }
            hasSettled = true
            savedStateHandle[KEY_INDEX] = index
            val settings = _state.value
            decidePlaybackOnSettings = !settings.settingsLoaded
            _state.update {
                it.copy(
                    currentIndex = index,
                    isPlaying = settings.settingsLoaded && settings.autoplayEnabled
                )
            }
        }
        pushWindow()
        applyPlayback()
    }

    private fun observeSettings() {
        viewModelScope.launch {
            observeVideoSettingsUseCase(Unit).collect { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Success -> applySettings(output.result)
                    // Reading failed and the flow ended: play with the defaults rather than never starting.
                    is UseCaseOutputWithStatus.Failed -> {
                        applySettings(output.failedResult ?: VideoSettings())
                        _events.send(VideoFeedEvent.ShowMessage(R.string.video_settings_load_failed))
                    }

                    is UseCaseOutputWithStatus.Progress -> Unit
                }
            }
        }
    }

    private fun applySettings(settings: VideoSettings) {
        _state.update {
            it.copy(
                autoplayEnabled = settings.autoplay,
                engineType = settings.engine,
                settingsLoaded = true,
                isPlaying = if (decidePlaybackOnSettings) settings.autoplay else it.isPlaying,
            )
        }
        decidePlaybackOnSettings = false
        if (engine.value?.type != settings.engine) switchEngine(settings.engine)
        applyPlayback()
    }

    /** Swaps engines, carrying the current item and position over (the shared disk cache makes this quick). */
    private fun switchEngine(type: PlaybackEngineType) {
        val old = engine.value
        if (old != null) {
            if (hasSettled) pendingSeek = _state.value.currentIndex to old.currentPosition()
            old.release()
        }
        engine.value = engineFactory.create(type)
        pushWindow()
    }

    private fun pushWindow() {
        val active = engine.value ?: return
        if (!hasSettled) return
        val index = _state.value.currentIndex
        active.updateWindow(index, window)
        val (seekIndex, position) = pendingSeek ?: return
        if (seekIndex != index) {
            pendingSeek = null
        } else if (index in window) {
            if (position > 0) active.seekTo(position)
            pendingSeek = null
        }
    }

    private fun applyPlayback() {
        val active = engine.value ?: return
        val state = _state.value
        if (screenActive && !onLoadMorePage && state.settingsLoaded && state.isPlaying) active.play() else active.pause()
    }

    private fun observeNetwork() {
        networkMonitor.isOnline
            .onEach { online ->
                val wasOnline = _state.value.isOnline
                _state.update { it.copy(isOnline = online) }
                if (online && !wasOnline) {
                    val index = _state.value.currentIndex
                    if (state.value.playbackStates[index] is ItemPlaybackState.Error) engine.value?.retry(
                        index
                    )
                    _events.send(VideoFeedEvent.RetryFeed)
                }
            }
            .launchIn(viewModelScope)
    }

    /**
     * Saves autoplay. Turning it on also starts the current video; [applyToCurrent] also pauses it when turning it
     * off (the assistant's "open videos without autoplay"), while the on-screen toggle leaves a playing video alone.
     */
    private suspend fun saveAutoplay(enabled: Boolean, applyToCurrent: Boolean): Boolean {
        var saved = false
        setAutoplayUseCase(enabled).collect { output ->
            when (output) {
                is UseCaseOutputWithStatus.Progress -> Unit // a local save: nothing to show meanwhile
                is UseCaseOutputWithStatus.Success -> {
                    saved = true
                    if (enabled || applyToCurrent) {
                        _state.update { it.copy(autoplayEnabled = enabled, isPlaying = enabled) }
                        applyPlayback()
                    }
                }

                is UseCaseOutputWithStatus.Failed ->
                    _events.send(VideoFeedEvent.ShowMessage(R.string.video_settings_save_failed))
            }
        }
        return saved
    }

    private suspend fun saveEngine(type: PlaybackEngineType) {
        setPlaybackEngineUseCase(type).collect { output ->
            when (output) {
                is UseCaseOutputWithStatus.Progress -> Unit // a local save: nothing to show meanwhile
                is UseCaseOutputWithStatus.Success -> Unit  // the engine follows the saved setting
                is UseCaseOutputWithStatus.Failed ->
                    _events.send(VideoFeedEvent.ShowMessage(R.string.video_settings_save_failed))
            }
        }
    }

    /** Runs assistant commands meant for the video feed through the same paths the screen uses. */
    private fun observeAssistantCommands() {
        observeAssistantCommandsUseCase(AppDestination.VIDEO)
            .onEach { command ->
                viewModelScope.launch { reportAssistantOutcomeUseCase(handleAssistantCommand(command)) }
            }
            .launchIn(viewModelScope)
    }

    private suspend fun handleAssistantCommand(command: AssistantCommand): AssistantOutcome {
        val request = VideoRequest.from(command)
            ?: return command.outcome(AssistantOutcomeStatus.INVALID_ARGUMENT)
        return when (request) {
            is VideoRequest.OpenFeed -> {
                val autoplay =
                    request.autoplay ?: return command.success(R.string.assistant_video_opened)
                if (!saveAutoplay(autoplay, applyToCurrent = true)) {
                    command.outcome(
                        AssistantOutcomeStatus.FAILED,
                        R.string.assistant_video_settings_failed
                    )
                } else {
                    command.success(if (autoplay) R.string.assistant_video_opened_autoplay_on else R.string.assistant_video_opened_autoplay_off)
                }
            }

            is VideoRequest.SetAutoplay -> {
                if (!saveAutoplay(request.enabled, applyToCurrent = true)) {
                    command.outcome(
                        AssistantOutcomeStatus.FAILED,
                        R.string.assistant_video_settings_failed
                    )
                } else {
                    command.success(if (request.enabled) R.string.assistant_video_autoplay_on else R.string.assistant_video_autoplay_off)
                }
            }
        }
    }
}