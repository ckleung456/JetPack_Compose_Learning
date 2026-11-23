package com.example.feature.assistant.domain

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantOutcome
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.feature.assistant.R
import com.example.feature.assistant.nlu.AssistantIntentResolver
import com.example.feature.assistant.nlu.PendingParam
import com.example.feature.assistant.nlu.Resolution
import com.example.shared.lib.assistant.AssistantCommandBus
import java.io.Serializable
import javax.inject.Inject
import javax.inject.Singleton

/** A tappable chip under the chat. */
sealed interface AssistantSuggestion : Serializable {
    val label: AssistantMessage

    /** Sends the label's text as if typed. */
    data class SendText(override val label: AssistantMessage) : AssistantSuggestion

    /** Runs [functionId] with the parameters found in [text] (a "did you mean" choice). */
    data class Choose(override val label: AssistantMessage, val functionId: String, val text: String) : AssistantSuggestion
}

/** What the assistant says back for one user message. */
data class AssistantTurn(
    val replies: List<AssistantMessage>,
    val suggestions: List<AssistantSuggestion> = emptyList(),
    /** Set when the assistant asked a question; the next message is the answer. */
    val pending: PendingParam? = null,
    val outcomes: List<AssistantOutcome> = emptyList(),
) {
    /** Whether every command in the turn ran successfully and nothing is left to ask. */
    val isComplete: Boolean
        get() = pending == null && outcomes.isNotEmpty() && outcomes.all { it.isSuccess } &&
            suggestions.none { it is AssistantSuggestion.Choose }
}

/**
 * Handles one user message end to end. It splits "open business then filter beer" into parts and resolves each
 * part on the screen the previous part leaves the user on. It runs each part and turns the result into replies,
 * chips and an optional follow-up question. It stops at the first part that fails or needs the user.
 */
@Singleton
class AssistantEngine @Inject constructor(
    private val resolver: AssistantIntentResolver,
    private val executor: AssistantActionExecutor,
    private val catalog: AssistantCatalog,
    private val bus: AssistantCommandBus,
) {
    companion object {
        private val COMPOUND_SEPARATOR = Regex("(?i)\\s*,?\\s*\\b(?:and then|then|after that|afterwards)\\b\\s*")

        val starterSuggestions: List<AssistantSuggestion> = listOf(
            AssistantSuggestion.SendText(AssistantMessage.Resource(R.string.assistant_starter_open_business)),
            AssistantSuggestion.SendText(AssistantMessage.Resource(R.string.assistant_starter_search_countries)),
            AssistantSuggestion.SendText(AssistantMessage.Resource(R.string.assistant_starter_filter_beer)),
            AssistantSuggestion.SendText(AssistantMessage.Resource(R.string.assistant_starter_open_doordash)),
            AssistantSuggestion.SendText(AssistantMessage.Resource(R.string.assistant_starter_open_videos)),
        )

        fun splitCompound(text: String): List<String> =
            text.split(COMPOUND_SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Handles [text]. If [pending] is set and [text] is not a new request, it answers that question. */
    suspend fun handle(text: String, pending: PendingParam? = null): AssistantTurn {
        if (pending != null && !resolver.looksLikeRequest(text)) {
            return runOne(resolver.fill(pending, text), text)
        }
        val parts = splitCompound(text)
        if (parts.isEmpty()) return unrecognized()
        val replies = mutableListOf<AssistantMessage>()
        val outcomes = mutableListOf<AssistantOutcome>()
        var context: AppDestination? = bus.currentDestination.value
        var last = AssistantTurn(replies = emptyList())
        for (part in parts) {
            val resolution = resolver.resolve(part, context)
            last = runOne(resolution, part)
            replies += last.replies
            outcomes += last.outcomes
            if (!last.isComplete) break
            context = (resolution as? Resolution.Execute)?.command?.let(::destinationAfter) ?: context
        }
        return last.copy(replies = replies, outcomes = outcomes)
    }

    /** Runs the function the user picked from a "did you mean" chip. */
    suspend fun choose(functionId: String, text: String): AssistantTurn =
        runOne(resolver.resolveFor(functionId, text), text)

    private suspend fun runOne(resolution: Resolution, text: String): AssistantTurn = when (resolution) {
        is Resolution.Execute -> {
            val outcome = executor.execute(resolution.command)
            val reply = outcome.message ?: AssistantMessage.Resource(defaultMessage(outcome.status))
            val chips = if (resolution.command.functionId == GlobalAssistantSkill.HELP) starterSuggestions else emptyList()
            AssistantTurn(replies = listOf(reply), suggestions = chips, outcomes = listOf(outcome))
        }
        is Resolution.AskParam -> {
            val prompt = catalog.find(resolution.pending.functionId)?.param(resolution.pending.missing)?.prompt
                ?: AssistantMessage.Resource(R.string.assistant_outcome_invalid)
            AssistantTurn(replies = listOf(prompt), pending = resolution.pending)
        }
        is Resolution.Clarify -> AssistantTurn(
            replies = listOf(AssistantMessage.Resource(R.string.assistant_clarify)),
            suggestions = resolution.candidates.map { AssistantSuggestion.Choose(it.title, it.id, text) },
        )
        Resolution.Unrecognized -> unrecognized()
    }

    /** The screen a successful [command] leaves the user on, so "open business then filter beer" filters there. */
    private fun destinationAfter(command: AssistantCommand): AppDestination? =
        command.destination
            ?: command.args[GlobalAssistantSkill.PARAM_DESTINATION]?.let { GlobalAssistantSkill.destinations[it] }

    private fun unrecognized() = AssistantTurn(
        replies = listOf(AssistantMessage.Resource(R.string.assistant_not_understood)),
        suggestions = starterSuggestions,
    )

    private fun defaultMessage(status: AssistantOutcomeStatus): Int = when (status) {
        AssistantOutcomeStatus.SUCCESS -> R.string.assistant_outcome_done
        AssistantOutcomeStatus.NOT_FOUND -> R.string.assistant_outcome_not_found
        AssistantOutcomeStatus.INVALID_ARGUMENT -> R.string.assistant_outcome_invalid
        AssistantOutcomeStatus.FAILED -> R.string.assistant_outcome_failed
        AssistantOutcomeStatus.SUPERSEDED -> R.string.assistant_outcome_superseded
        AssistantOutcomeStatus.TIMEOUT -> R.string.assistant_outcome_timeout
    }
}
