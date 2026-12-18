package com.example.feature.chat.ui.fab

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.usecase.ObserveTotalUnreadUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class ChatFabViewModel @Inject constructor(
    observeTotalUnread: ObserveTotalUnreadUseCase,
) : ViewModel() {
    /** Unread messages across all rooms; 0 hides the badge. A failure keeps the last count. */
    val unreadCount: StateFlow<Int> = observeTotalUnread(Unit)
        .filterIsInstance<UseCaseOutputWithStatus.Success<Int>>()
        .map { it.result }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
}
