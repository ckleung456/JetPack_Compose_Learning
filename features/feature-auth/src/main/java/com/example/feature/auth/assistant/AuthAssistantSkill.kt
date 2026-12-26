package com.example.feature.auth.assistant

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantFunctionSpec
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantSkill
import com.example.domain.assistant.ParamSpec
import com.example.domain.assistant.ParamType
import com.example.feature.auth.R
import com.example.feature.auth.api.AuthAssistantContract.PARAM_MODE
import com.example.feature.auth.api.AuthAssistantContract.SET_SERVER_MODE
import com.example.feature.auth.api.ServerModeChoice
import javax.inject.Inject

class AuthAssistantSkill @Inject constructor() : AssistantSkill {
    companion object {
        val modeChoice = ParamType.Choice(
            linkedMapOf(
                ServerModeChoice.LOCAL.argValue to setOf("local", "offline", "off"),
                ServerModeChoice.SERVER.argValue to setOf("server", "online", "on"),
            )
        )
    }

    override val functions: List<AssistantFunctionSpec> = listOf(
        AssistantFunctionSpec(
            id = SET_SERVER_MODE,
            destination = AppDestination.SETTINGS,
            title = AssistantMessage.Resource(R.string.assistant_fn_set_server_mode),
            examples = listOf(
                "switch to {mode} mode",
            ),
            params = listOf(
                ParamSpec(
                    PARAM_MODE,
                    modeChoice,
                    AssistantMessage.Resource(R.string.assistant_prompt_server_mode)
                ),
            ),
            keywords = setOf("server", "mode"),
        ),
    )
}
