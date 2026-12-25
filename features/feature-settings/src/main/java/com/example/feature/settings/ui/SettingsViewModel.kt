package com.example.feature.settings.ui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import com.example.presentation.settings.SettingsSection
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import javax.inject.Inject

@Immutable
data class SettingsState(val sections: ImmutableList<SettingsSection>)

sealed interface SettingsAction {
    data object OnBackClick : SettingsAction
}

sealed interface SettingsEvent {
    data object NavigateBack : SettingsEvent
}

/**
 * The Settings screen: the sections features contribute, in their order. Each section's content has its own
 * ViewModel in its own feature (and takes the assistant commands meant for it), so this one only arranges them.
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    sections: Set<@JvmSuppressWildcards SettingsSection>,
) : ViewModel() {

    private val _state = MutableStateFlow(SettingsState(sections.sortedWith(compareBy({ it.order }, { it.key })).toImmutableList()))
    val state: StateFlow<SettingsState> = _state.asStateFlow()

    private val _events = Channel<SettingsEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    fun onAction(action: SettingsAction) {
        when (action) {
            SettingsAction.OnBackClick -> _events.trySend(SettingsEvent.NavigateBack)
        }
    }
}
