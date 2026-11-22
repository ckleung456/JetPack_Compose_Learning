package com.example.feature.assistant.nlu

import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantFunctionSpec
import com.example.domain.assistant.ParamSpec
import com.example.domain.assistant.ParamType
import javax.inject.Inject
import javax.inject.Singleton

/** Why a command's arguments were rejected. */
sealed interface ArgumentProblem {
    data class Missing(val param: ParamSpec) : ArgumentProblem

    data class NotAnOption(val param: ParamSpec, val value: String) : ArgumentProblem
}

/**
 * Checks a command's arguments against its [AssistantFunctionSpec] before it runs. Commands also come from
 * outside the app (AppFunctions), so values are normalized here too: a choice accepts any of its words in any case
 * ("Breweries" -> "beer"), text is trimmed, and defaults are filled in.
 */
@Singleton
class AssistantArgumentValidator @Inject constructor() {
    private val slots = SlotExtractor(TextAnalyzer(vocabulary = emptySet()))

    /** The command with normalized arguments, or the first problem found. */
    fun validate(spec: AssistantFunctionSpec, command: AssistantCommand): Pair<AssistantCommand?, ArgumentProblem?> {
        val args = mutableMapOf<String, String>()
        for (param in spec.params) {
            val raw = command.args[param.name]?.trim()?.takeIf { it.isNotEmpty() } ?: param.defaultValue
            if (raw == null) {
                if (param.required) return null to ArgumentProblem.Missing(param)
                continue
            }
            val value = when (val type = param.type) {
                is ParamType.Choice -> slots.normalizeChoice(type, raw) ?: return null to ArgumentProblem.NotAnOption(param, raw)
                else -> raw
            }
            args[param.name] = value
        }
        return command.copy(destination = spec.destination, args = args) to null
    }
}
