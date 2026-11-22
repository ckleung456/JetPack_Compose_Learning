package com.example.shared.lib.assistant

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantOutcome
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import javax.inject.Inject

/**
 * The assistant commands meant for one feature. Each command is taken off the bus as it is emitted, so only one
 * collector handles it, including a command that was waiting before the collector started.
 */
class ObserveAssistantCommandsUseCase @Inject constructor(
    private val bus: AssistantCommandBus
) {
    operator fun invoke(destination: AppDestination): Flow<AssistantCommand> =
        bus.pendingCommand(destination)
            .filterNotNull()
            .filter { command -> bus.consume(command) }
}

/** Tells whoever sent a command how it went. */
class ReportAssistantOutcomeUseCase @Inject constructor(
    private val bus: AssistantCommandBus
) {
    operator fun invoke(outcome: AssistantOutcome) = bus.report(outcome)
}
