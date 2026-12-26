package com.example.domain.assistant

/** The top-level sections of the app the assistant can open. */
enum class AppDestination { COUNTRIES, DOORDASH, BUSINESS, VIDEO, SETTINGS }

/**
 * Describes one function the assistant can call: what it is called, which feature owns it, how people tend to ask
 * for it, and which parameters it needs.
 *
 * The intent resolver indexes [examples] for full-text ranking. Write a placeholder like `{query}` where a parameter
 * value goes; it is left out of the index. A [ParamType.Choice] placeholder is expanded with each option, so
 * "show {category} places" also indexes "show pizza places" and "show beer places".
 *
 * @param destination the feature that runs the function, or `null` for app-wide functions such as opening a tab.
 * @param title the label shown on a "did you mean" chip.
 * @param keywords extra words that point to this function but do not read naturally in an example phrase.
 */
data class AssistantFunctionSpec(
    val id: String,
    val destination: AppDestination?,
    val title: AssistantMessage,
    val examples: List<String>,
    val params: List<ParamSpec> = emptyList(),
    val keywords: Set<String> = emptySet(),
) {
    init {
        require(id.isNotBlank()) { "Function id must not be blank" }
        require(examples.isNotEmpty()) { "Function $id needs at least one example" }
        require(params.map { it.name }
            .toSet().size == params.size) { "Function $id has duplicate parameter names" }
    }

    fun param(name: String): ParamSpec? = params.firstOrNull { it.name == name }
}

/**
 * A parameter of an [AssistantFunctionSpec].
 *
 * @param prompt the follow-up question the assistant asks when a required value is missing.
 * @param defaultValue used when the value is missing and the parameter is not [required].
 */
data class ParamSpec(
    val name: String,
    val type: ParamType,
    val prompt: AssistantMessage,
    val required: Boolean = true,
    val defaultValue: String? = null,
)

/** What kind of value a [ParamSpec] holds; it decides how the value is pulled out of a sentence. */
sealed interface ParamType {
    /** Free text such as a search query ("ab", "pizza near the park"). */
    data object FreeText : ParamType

    /** The name of something in a list (a business, restaurant or country), matched fuzzily by the feature. */
    data object EntityName : ParamType

    /** A street address or place. */
    data object Address : ParamType

    /**
     * One of a fixed set of values. [options] maps each value to the words that mean it, e.g.
     * `"beer" to setOf("beer", "bar", "brewery", "pub")`. Options are checked in order, so put the more specific
     * ones first (e.g. "unlike" before "like").
     */
    data class Choice(val options: Map<String, Set<String>>) : ParamType {
        init {
            require(options.isNotEmpty()) { "A choice needs at least one option" }
        }
    }
}

/** A feature's contribution to the assistant: the functions it can run. */
interface AssistantSkill {
    val functions: List<AssistantFunctionSpec>
}
