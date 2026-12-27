package com.example.myapplication.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation3.runtime.NavKey
import com.example.domain.assistant.AppDestination
import com.example.feature.chat.api.ChatRoute
import com.example.myapplication.usecase.CanOpenChatRoomUseCase
import com.example.shared.lib.assistant.AssistantCommandBus
import com.example.shared.lib.assistant.NavigationRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One change to the current tab's back stack, run by the app shell's navigator. */
sealed interface ShellNavigationStep {
    data class Navigate(val route: NavKey) : ShellNavigationStep
    data object Back : ShellNavigationStep
}

/**
 * State and navigation requests for the app shell (bottom navigation, floating buttons):
 * - forwards the assistant's navigation requests, and tells it which tab is showing;
 * - turns deep links (a tapped chat notification) into back-stack steps.
 */
@HiltViewModel
class AppShellViewModel @Inject constructor(
    private val bus: AssistantCommandBus,
    private val canOpenChatRoom: CanOpenChatRoomUseCase,
) : ViewModel() {
    val navigationRequests: Flow<NavigationRequest> = bus.navigationRequests

    /**
     * Steps for each deep link, in order. Buffered, so a link that arrives before the UI collects (the intent that
     * started the activity) is kept until it does.
     */
    private val _deepLinkSteps = Channel<List<ShellNavigationStep>>(Channel.BUFFERED)
    val deepLinkSteps: Flow<List<ShellNavigationStep>> = _deepLinkSteps.receiveAsFlow()

    /** The screen on top of the current tab, as last reported by the shell; null before the UI starts. */
    private var currentRoute: NavKey? = null

    /** Tapped notifications' room ids, handled one at a time, so their steps come out in the order they arrived. */
    private val openedRooms = Channel<String?>(Channel.UNLIMITED)

    init {
        viewModelScope.launch {
            for (roomId in openedRooms) openRoom(roomId)
        }
    }

    fun onTabChanged(destination: AppDestination?) = bus.setCurrentDestination(destination)

    fun onRouteChanged(route: NavKey?) {
        currentRoute = route
    }

    /**
     * A chat notification was tapped: open that room, if it is one of the user's, with the room list beneath it so Back leads there.
     *
     * - Already showing that room: nothing to do.
     * - Showing another room: replace it, so rooms don't pile up.
     * - Showing the room list: open the room on top.
     * - Anywhere else: open the room list, then the room.
     */
    fun onChatNotificationOpened(roomId: String?) {
        openedRooms.trySend(roomId)
    }

    private suspend fun openRoom(roomId: String?) {
        // Only the user's own rooms: the intent can come from any app (see CanOpenChatRoomUseCase).
        if (roomId == null || !canOpenChatRoom(roomId)) return
        val target = ChatRoute.Room(roomId)
        val steps = when (currentRoute) {
            target -> return
            is ChatRoute.Room -> listOf(ShellNavigationStep.Back, ShellNavigationStep.Navigate(target))
            ChatRoute.Rooms -> listOf(ShellNavigationStep.Navigate(target))
            else -> listOf(ShellNavigationStep.Navigate(ChatRoute.Rooms), ShellNavigationStep.Navigate(target))
        }
        // Assume the steps will run, so a second link that arrives before the shell reports back builds on them.
        currentRoute = target
        _deepLinkSteps.trySend(steps)
    }
}
