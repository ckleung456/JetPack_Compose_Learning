package com.example.feature.assistant.domain

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantFunctionSpec
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantSkill
import com.example.domain.assistant.ParamSpec
import com.example.domain.assistant.ParamType
import com.example.feature.assistant.R
import javax.inject.Inject

/** App-wide functions the assistant runs itself: open a section, go back, show help. */
class GlobalAssistantSkill @Inject constructor() : AssistantSkill {
    companion object {
        const val OPEN_FEATURE = "open_feature"
        const val GO_BACK = "go_back"
        const val HELP = "help"
        const val PARAM_DESTINATION = "destination"

        /** Values of [PARAM_DESTINATION]; each maps to an [AppDestination]. */
        val destinations: Map<String, AppDestination> = mapOf(
            "countries" to AppDestination.COUNTRIES,
            "doordash" to AppDestination.DOORDASH,
            "business" to AppDestination.BUSINESS,
            "videos" to AppDestination.VIDEO,
            "settings" to AppDestination.SETTINGS,
        )

        val destinationChoice = ParamType.Choice(
            linkedMapOf(
                "countries" to setOf("country", "countries", "nation", "nations"),
                "doordash" to setOf("doordash", "restaurant", "restaurants", "food", "delivery"),
                "business" to setOf("business", "businesses", "yelp", "place", "places", "shop", "shops"),
                // The lexicon maps clips, reels, shorts, feed... to "video"; listing them here would only add duplicate
                // ranking documents.
                "videos" to setOf("video", "videos"),
                "settings" to setOf("settings", "setting"),
            )
        )
    }

    override val functions: List<AssistantFunctionSpec> = listOf(
        AssistantFunctionSpec(
            id = OPEN_FEATURE,
            destination = null,
            title = AssistantMessage.Resource(R.string.assistant_fn_open_feature),
            examples = listOf(
                "open {destination}",
                "go to {destination}",
                "take me to {destination}",
                "navigate to the {destination} page",
                "switch to the {destination} tab",
                "show me {destination}",
            ),
            params = listOf(
                ParamSpec(
                    name = PARAM_DESTINATION,
                    type = destinationChoice,
                    prompt = AssistantMessage.Resource(R.string.assistant_prompt_destination),
                )
            ),
        ),
        AssistantFunctionSpec(
            id = GO_BACK,
            destination = null,
            title = AssistantMessage.Resource(R.string.assistant_fn_go_back),
            examples = listOf("go back", "back", "previous screen", "return to the previous page"),
        ),
        AssistantFunctionSpec(
            id = HELP,
            destination = null,
            title = AssistantMessage.Resource(R.string.assistant_fn_help),
            examples = listOf("help", "what can you do", "show commands", "how does this work"),
        ),
    )
}
