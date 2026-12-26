package com.example.domain.assistant

import java.io.Serializable
import java.util.UUID

/**
 * Text the assistant shows. Features return [Resource]s with their own string ids so replies are localized; the UI
 * resolves them. It is [Serializable] so chat history survives process death in a `SavedStateHandle`.
 */
sealed interface AssistantMessage : Serializable {
    data class Resource(val resId: Int, val args: List<String> = emptyList()) : AssistantMessage

    data class Text(val value: String) : AssistantMessage
}

/**
 * A resolved request to run one function. [args] holds the parameter values by [ParamSpec.name].
 * [id] ties the command to the [AssistantOutcome] the feature reports back.
 */
data class AssistantCommand(
    val functionId: String,
    val destination: AppDestination?,
    val args: Map<String, String> = emptyMap(),
    val id: String = UUID.randomUUID().toString(),
) {
    fun arg(name: String): String? = args[name]?.takeIf { it.isNotBlank() }
}

enum class AssistantOutcomeStatus {
    SUCCESS,

    /** The named item (business, restaurant, country) was not in the list. */
    NOT_FOUND,

    /** A parameter was missing or had a value the function does not accept. */
    INVALID_ARGUMENT,

    /** The feature could not do it, e.g. its list failed to load. */
    FAILED,

    /** A newer command for the same feature replaced this one before it ran. */
    SUPERSEDED,

    /** The feature did not answer in time. */
    TIMEOUT,
}

data class AssistantOutcome(
    val commandId: String,
    val status: AssistantOutcomeStatus,
    val message: AssistantMessage? = null,
) {
    val isSuccess: Boolean get() = status == AssistantOutcomeStatus.SUCCESS
}

/** This command's outcome, with an optional string-resource message. */
fun AssistantCommand.outcome(
    status: AssistantOutcomeStatus,
    resId: Int? = null,
    vararg args: String
) = AssistantOutcome(
    commandId = id,
    status = status,
    message = resId?.let { AssistantMessage.Resource(it, args.toList()) },
)

fun AssistantCommand.success(resId: Int, vararg args: String) =
    outcome(AssistantOutcomeStatus.SUCCESS, resId, *args)
