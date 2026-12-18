package com.example.feature.chat.ui.fab

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.feature.chat.usecase.ObserveTotalUnreadUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class ChatFabViewModel @Inject constructor(
    observeTotalUnread: ObserveTotalUnreadUseCase,
) : ViewModel() {
    /** Unread messages across all rooms; 0 hides the badge. */
    val unreadCount: StateFlow<Int> = observeTotalUnread()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
}
