package com.example.feature.assistant.domain

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantOutcome
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.feature.assistant.R
import com.example.feature.assistant.nlu.ArgumentProblem
import com.example.feature.assistant.nlu.AssistantArgumentValidator
import com.example.shared.lib.assistant.AssistantCommandBus
import com.example.shared.lib.assistant.NavigationRequest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

data class AssistantConfig(
    /** How long to wait for a feature to report back. Features wait for their list to load, so keep it generous. */
    val commandTimeout: Duration = 15.seconds,
)

/**
 * Runs an [AssistantCommand]. The in-app chat and the AppFunction service both come through here, so the two
 * paths behave the same.
 *
 * App-wide functions ([GlobalAssistantSkill]) run here. A feature function is validated, then handed to the
 * feature through [AssistantCommandBus.dispatch] (which also opens the feature's first screen), and this waits for
 * the feature's [AssistantOutcome].
 */
@Singleton
class AssistantActionExecutor @Inject constructor(
    private val bus: AssistantCommandBus,
    private val catalog: AssistantCatalog,
    private val validator: AssistantArgumentValidator,
    private val config: AssistantConfig,
) {
    suspend fun execute(command: AssistantCommand): AssistantOutcome {
        val spec = catalog.find(command.functionId)
            ?: return outcome(command, AssistantOutcomeStatus.INVALID_ARGUMENT)
        val (valid, problem) = validator.validate(spec, command)
        if (valid == null) {
            val message = (problem as? ArgumentProblem.Missing)?.param?.prompt
                ?: (problem as? ArgumentProblem.NotAnOption)?.param?.prompt
            return outcome(command, AssistantOutcomeStatus.INVALID_ARGUMENT, message)
        }
        return if (spec.destination == null) runGlobal(valid) else runInFeature(valid)
    }

    private fun runGlobal(command: AssistantCommand): AssistantOutcome = when (command.functionId) {
        GlobalAssistantSkill.OPEN_FEATURE -> {
            val destination = GlobalAssistantSkill.destinations.getValue(command.args.getValue(GlobalAssistantSkill.PARAM_DESTINATION))
            bus.navigate(NavigationRequest.To(destination, popToRoot = false))
            outcome(command, AssistantOutcomeStatus.SUCCESS, AssistantMessage.Resource(openedMessage(destination)))
        }
        GlobalAssistantSkill.GO_BACK -> {
            bus.navigate(NavigationRequest.Back)
            outcome(command, AssistantOutcomeStatus.SUCCESS, AssistantMessage.Resource(R.string.assistant_went_back))
        }
        GlobalAssistantSkill.HELP ->
            outcome(command, AssistantOutcomeStatus.SUCCESS, AssistantMessage.Resource(R.string.assistant_help))
        else -> outcome(command, AssistantOutcomeStatus.INVALID_ARGUMENT)
    }

    private suspend fun runInFeature(command: AssistantCommand): AssistantOutcome = coroutineScope {
        // Subscribe before dispatching: a feature that is already on screen can answer straight away.
        val answer = async(start = CoroutineStart.UNDISPATCHED) {
            bus.outcomes.first { it.commandId == command.id }
        }
        bus.dispatch(command)
        withTimeoutOrNull(config.commandTimeout) { answer.await() }
            ?: outcome(command, AssistantOutcomeStatus.TIMEOUT).also { answer.cancel() }
    }

    private fun outcome(command: AssistantCommand, status: AssistantOutcomeStatus, message: AssistantMessage? = null) =
        AssistantOutcome(commandId = command.id, status = status, message = message)

    private fun openedMessage(destination: AppDestination): Int = when (destination) {
        AppDestination.COUNTRIES -> R.string.assistant_opened_countries
        AppDestination.DOORDASH -> R.string.assistant_opened_doordash
        AppDestination.BUSINESS -> R.string.assistant_opened_business
        AppDestination.VIDEO -> R.string.assistant_opened_videos
        AppDestination.SETTINGS -> R.string.assistant_opened_settings
    }
}
