package com.example.feature.doordash.assistant

import com.example.domain.assistant.AppDestination
import com.example.feature.doordash.api.DoordashAssistantContract.OPEN
import com.example.feature.doordash.api.DoordashAssistantContract.PARAM_LIKED
import com.example.feature.doordash.api.DoordashAssistantContract.PARAM_NAME
import com.example.feature.doordash.api.DoordashAssistantContract.REFRESH
import com.example.feature.doordash.api.DoordashAssistantContract.SET_LIKED
import com.example.domain.assistant.AssistantFunctionSpec
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantSkill
import com.example.domain.assistant.CommonParams
import com.example.domain.assistant.ParamSpec
import com.example.domain.assistant.ParamType
import com.example.feature.doordash.R
import javax.inject.Inject

/** What the assistant can do on the DoorDash screen. */
class DoordashAssistantSkill @Inject constructor() : AssistantSkill {

    private val nameParam = ParamSpec(
        PARAM_NAME, ParamType.EntityName, AssistantMessage.Resource(R.string.assistant_prompt_restaurant_name)
    )

    override val functions: List<AssistantFunctionSpec> = listOf(
        AssistantFunctionSpec(
            id = REFRESH,
            destination = AppDestination.DOORDASH,
            title = AssistantMessage.Resource(R.string.assistant_fn_refresh_restaurants),
            examples = listOf("refresh restaurants", "reload doordash", "refresh", "update the restaurant list"),
        ),
        AssistantFunctionSpec(
            id = OPEN,
            destination = AppDestination.DOORDASH,
            title = AssistantMessage.Resource(R.string.assistant_fn_open_restaurant),
            examples = listOf(
                "open restaurant {name}",
                "show details for {name}",
                "open {name}",
                "tell me about {name}",
                "show me {name}",
            ),
            params = listOf(nameParam),
        ),
        AssistantFunctionSpec(
            id = SET_LIKED,
            destination = AppDestination.DOORDASH,
            title = AssistantMessage.Resource(R.string.assistant_fn_set_restaurant_liked),
            examples = listOf(
                "like {name}",
                "add {name} to favorites",
                "unlike {name}",
                "remove {name} from favorites",
                "heart the restaurant {name}",
                "save {name}",
            ),
            params = listOf(
                nameParam,
                ParamSpec(
                    PARAM_LIKED, CommonParams.liked, AssistantMessage.Resource(R.string.assistant_prompt_restaurant_liked),
                    required = false, defaultValue = CommonParams.LIKED_TRUE,
                ),
            ),
        ),
    )
}

