package com.example.myapplication.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation3.runtime.NavKey
import com.example.domain.assistant.AppDestination
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.myapplication.model.domain.OpenChatRoomError
import com.example.myapplication.model.domain.OpenRoomInput
import com.example.myapplication.model.domain.ShellNavigationStep
import com.example.myapplication.usecase.OpenChatRoomUseCase
import com.example.shared.lib.assistant.AssistantCommandBus
import com.example.shared.lib.assistant.NavigationRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AppShellViewModel @Inject constructor(
    private val bus: AssistantCommandBus,
    private val openChatRoomUseCase: OpenChatRoomUseCase,
) : ViewModel() {
    companion object {
        private const val TAG = "AppShellViewModel"
    }

    val navigationRequests: Flow<NavigationRequest> = bus.navigationRequests

    private val _deepLinkSteps = Channel<List<ShellNavigationStep>>(Channel.BUFFERED)
    val deepLinkSteps: Flow<List<ShellNavigationStep>> = _deepLinkSteps.receiveAsFlow()

    private var currentRoute: NavKey? = null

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

    fun onChatNotificationOpened(roomId: String?) {
        openedRooms.trySend(roomId)
    }

    private suspend fun openRoom(roomId: String?) {
        openChatRoomUseCase(input = OpenRoomInput(roomId, currentRoute)).collect { output ->
            when (output) {
                is UseCaseOutputWithStatus.Progress -> Unit
                is UseCaseOutputWithStatus.Success -> {
                    val (target, steps) = output.result
                    if (steps.isEmpty()) return@collect // that room is already showing
                    currentRoute = target
                    _deepLinkSteps.trySend(steps)
                }

                is UseCaseOutputWithStatus.Failed -> when (output.error) {
                    OpenChatRoomError.NotTheUsersRoom -> Unit // the link just opens the app
                    else -> Log.w(
                        TAG,
                        "Couldn't open a chat room from a notification: ${output.error}"
                    )
                }
            }
        }
    }
}
