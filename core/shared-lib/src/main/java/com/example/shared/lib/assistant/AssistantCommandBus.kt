package com.example.shared.lib.assistant

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantOutcome
import com.example.domain.assistant.AssistantOutcomeStatus
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import javax.inject.Inject
import javax.inject.Singleton

/** A request for the app shell to change screens. */
sealed interface NavigationRequest {
    /** Switch to [destination]'s tab. With [popToRoot], also return to that tab's first screen. */
    data class To(val destination: AppDestination, val popToRoot: Boolean) : NavigationRequest

    data object Back : NavigationRequest
}

/**
 * Carries assistant commands from whoever resolved them (the in-app chat or the AppFunction service) to the app
 * shell and the features, and carries the outcomes back.
 *
 * - [navigationRequests] has one consumer, the app shell, which owns the navigator.
 * - Feature commands are **pending and consume-once**, one slot per [AppDestination]. A command sent before the
 *   feature's ViewModel exists waits until the ViewModel is created and takes it. A newer command for the same
 *   feature replaces an unconsumed older one, which is reported as [AssistantOutcomeStatus.SUPERSEDED].
 * - [outcomes] are hot: subscribe before calling [dispatch] so a quick answer is not missed.
 */
@Singleton
class AssistantCommandBus @Inject constructor() {
    private val navigation = Channel<NavigationRequest>(Channel.BUFFERED)
    val navigationRequests: Flow<NavigationRequest> = navigation.receiveAsFlow()

    private val pending: Map<AppDestination, MutableStateFlow<AssistantCommand?>> =
        AppDestination.entries.associateWith { MutableStateFlow(null) }

    private val _outcomes = MutableSharedFlow<AssistantOutcome>(extraBufferCapacity = 16)
    val outcomes: SharedFlow<AssistantOutcome> = _outcomes.asSharedFlow()

    private val _currentDestination = MutableStateFlow<AppDestination?>(null)

    /** The tab the user is on, kept up to date by the app shell. `null` until the UI starts. */
    val currentDestination: StateFlow<AppDestination?> = _currentDestination.asStateFlow()

    fun navigate(request: NavigationRequest) {
        navigation.trySend(request)
    }

    /** Opens the command's feature at its first screen and leaves the command there for the feature to take. */
    fun dispatch(command: AssistantCommand) {
        val destination =
            requireNotNull(command.destination) { "Command ${command.functionId} has no destination" }
        navigate(NavigationRequest.To(destination = destination, popToRoot = true))
        val replaced = slot(destination).getAndSet(command)
        if (replaced != null) {
            report(
                AssistantOutcome(
                    commandId = replaced.id,
                    status = AssistantOutcomeStatus.SUPERSEDED
                )
            )
        }
    }

    /** The unconsumed command for [destination], if any. */
    fun pendingCommand(destination: AppDestination): StateFlow<AssistantCommand?> =
        slot(destination).asStateFlow()

    /** Takes [command] off its slot. Returns `false` if it was already taken or replaced by a newer command. */
    fun consume(command: AssistantCommand): Boolean {
        val destination = command.destination ?: return false
        return slot(destination).compareAndSet(command, null)
    }

    fun report(outcome: AssistantOutcome) {
        _outcomes.tryEmit(outcome)
    }

    fun setCurrentDestination(destination: AppDestination?) {
        _currentDestination.value = destination
    }

    private fun slot(destination: AppDestination) = pending.getValue(destination)

    private fun <T> MutableStateFlow<T>.getAndSet(value: T): T {
        while (true) {
            val current = this.value
            if (compareAndSet(current, value)) return current
        }
    }
}
