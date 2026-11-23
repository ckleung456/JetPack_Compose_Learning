package com.example.feature.video.assistant

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantFunctionSpec
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantSkill
import com.example.domain.assistant.ParamSpec
import com.example.domain.assistant.ParamType
import com.example.feature.video.R
import com.example.feature.video.api.VideoAssistantContract.OPEN_FEED
import com.example.feature.video.api.VideoAssistantContract.PARAM_AUTOPLAY
import com.example.feature.video.api.VideoAssistantContract.SET_AUTOPLAY
import com.example.feature.video.api.VideoAutoplayChoice
import javax.inject.Inject

/** What the assistant can do with the video feed: open it (optionally choosing autoplay) and set autoplay. */
class VideoAssistantSkill @Inject constructor() : AssistantSkill {
    companion object {
        /**
         * Keys are [VideoAutoplayChoice.argValue], so the NLU and the API contract always agree. "Off" words come
         * first: "open videos without autoplay" contains no "on" word, but "turn autoplay off" must not be read as
         * "on" because of "turn".
         */
        val autoplayChoice = ParamType.Choice(
            linkedMapOf(
                VideoAutoplayChoice.OFF.argValue to setOf("off", "without", "no", "disable", "disabled", "stop"),
                VideoAutoplayChoice.ON.argValue to setOf("on", "with", "enable", "enabled"),
            )
        )
    }

    private fun spec(id: String, title: Int, examples: List<String>, params: List<ParamSpec>, keywords: Set<String> = emptySet()) =
        AssistantFunctionSpec(id, AppDestination.VIDEO, AssistantMessage.Resource(title), examples, params, keywords)

    override val functions: List<AssistantFunctionSpec> = listOf(
        spec(
            OPEN_FEED, R.string.assistant_fn_open_video_feed,
            // Few examples and a short choice list on purpose: each choice placeholder becomes one ranking document per
            // option word, and many extra "open" documents would weaken "open" for every other feature. "play videos"
            // alone is the app-wide open_feature ("play" means "open"), which keeps the setting.
            examples = listOf(
                "open videos {autoplay} autoplay",
                "show the video feed {autoplay} autoplay",
            ),
            params = listOf(
                // Optional and without a default: leaving it out keeps the saved setting.
                ParamSpec(PARAM_AUTOPLAY, autoplayChoice, AssistantMessage.Resource(R.string.assistant_prompt_video_autoplay), required = false),
            ),
        ),
        spec(
            SET_AUTOPLAY, R.string.assistant_fn_set_video_autoplay,
            examples = listOf(
                "turn {autoplay} autoplay",
                "turn {autoplay} video autoplay",
                "autoplay {autoplay}",
                "set autoplay {autoplay}",
                "{autoplay} autoplay",
                "{autoplay} autoplay for videos",
            ),
            params = listOf(
                ParamSpec(PARAM_AUTOPLAY, autoplayChoice, AssistantMessage.Resource(R.string.assistant_prompt_video_autoplay)),
            ),
            keywords = setOf("autoplay"),
        ),
    )
}
