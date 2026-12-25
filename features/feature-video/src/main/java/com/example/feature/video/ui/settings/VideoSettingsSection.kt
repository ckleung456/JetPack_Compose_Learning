package com.example.feature.video.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.video.R
import com.example.feature.video.model.domain.PlaybackEngineType
import com.example.feature.video.model.domain.VideoSettings
import com.example.feature.video.ui.components.VideoSettingsContent
import com.example.feature.video.usecase.ObserveVideoSettingsUseCase
import com.example.feature.video.usecase.SetAutoplayUseCase
import com.example.feature.video.usecase.SetPlaybackEngineUseCase
import com.example.presentation.settings.SettingsSection
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@Immutable
data class VideoSettingsSectionState(
    val autoplayEnabled: Boolean = true,
    val engineType: PlaybackEngineType = PlaybackEngineType.PRELOAD_MANAGER,
)

sealed interface VideoSettingsSectionAction {
    data class OnAutoplayChange(val enabled: Boolean) : VideoSettingsSectionAction
    data class OnEngineSelect(val engine: PlaybackEngineType) : VideoSettingsSectionAction
}

/** Settings › Videos: the same saved settings the feed's sheet and the assistant change. */
@HiltViewModel
class VideoSettingsSectionViewModel @Inject constructor(
    observeSettings: ObserveVideoSettingsUseCase,
    private val setAutoplay: SetAutoplayUseCase,
    private val setPlaybackEngine: SetPlaybackEngineUseCase,
) : ViewModel() {

    val state: StateFlow<VideoSettingsSectionState> = observeSettings(Unit)
        .filterIsInstance<UseCaseOutputWithStatus.Success<VideoSettings>>()
        .map { VideoSettingsSectionState(autoplayEnabled = it.result.autoplay, engineType = it.result.engine) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), VideoSettingsSectionState())

    fun onAction(action: VideoSettingsSectionAction) {
        viewModelScope.launch {
            when (action) {
                is VideoSettingsSectionAction.OnAutoplayChange -> setAutoplay(action.enabled).collect {}
                is VideoSettingsSectionAction.OnEngineSelect -> setPlaybackEngine(action.engine).collect {}
            }
        }
    }
}

class VideoSettingsSection @Inject constructor() : SettingsSection {
    override val key = "videos"
    override val order = 10
    override val title = R.string.video_settings

    @Composable
    override fun Content(modifier: Modifier) {
        val viewModel: VideoSettingsSectionViewModel = hiltViewModel()
        val state by viewModel.state.collectAsStateWithLifecycle()
        VideoSettingsContent(
            autoplayEnabled = state.autoplayEnabled,
            engineType = state.engineType,
            onAutoplayChange = { viewModel.onAction(VideoSettingsSectionAction.OnAutoplayChange(it)) },
            onEngineSelect = { viewModel.onAction(VideoSettingsSectionAction.OnEngineSelect(it)) },
            modifier = modifier.padding(horizontal = 16.dp),
        )
    }
}
