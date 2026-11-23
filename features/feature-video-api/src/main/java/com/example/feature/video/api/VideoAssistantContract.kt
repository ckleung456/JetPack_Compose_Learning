package com.example.feature.video.api

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand

/** Whether videos start on their own. [argValue] is how it travels in an [AssistantCommand]. */
enum class VideoAutoplayChoice(val argValue: String, val enabled: Boolean) {
    ON("on", true), OFF("off", false);

    companion object {
        fun fromArg(value: String?): VideoAutoplayChoice? = entries.firstOrNull { it.argValue == value }
        fun of(enabled: Boolean): VideoAutoplayChoice = if (enabled) ON else OFF
    }
}

/**
 * The assistant functions the Video feature offers: their ids and parameter names. Other modules (the assistant's
 * AppFunction layer) build calls with [VideoRequest] instead of raw strings.
 */
object VideoAssistantContract {
    /** Opens the feed; an optional [PARAM_AUTOPLAY] also saves the autoplay setting. */
    const val OPEN_FEED = "open_video_feed"
    /** Saves the autoplay setting. */
    const val SET_AUTOPLAY = "set_video_autoplay"

    const val PARAM_AUTOPLAY = "autoplay"
}

/** A typed Video assistant call. [toCommand] and [from] are the only places its arguments are named. */
sealed interface VideoRequest {
    val functionId: String
    val args: Map<String, String>

    fun toCommand(): AssistantCommand = AssistantCommand(functionId, AppDestination.VIDEO, args)

    /** Opens the feed. [autoplay] `null` keeps the saved setting. */
    data class OpenFeed(val autoplay: Boolean? = null) : VideoRequest {
        override val functionId get() = VideoAssistantContract.OPEN_FEED
        override val args get() = buildMap {
            autoplay?.let { put(VideoAssistantContract.PARAM_AUTOPLAY, VideoAutoplayChoice.of(it).argValue) }
        }
    }

    data class SetAutoplay(val enabled: Boolean) : VideoRequest {
        override val functionId get() = VideoAssistantContract.SET_AUTOPLAY
        override val args get() = mapOf(VideoAssistantContract.PARAM_AUTOPLAY to VideoAutoplayChoice.of(enabled).argValue)
    }

    companion object {
        /** The request a validated command stands for; `null` if it is not a Video call or a value is missing. */
        fun from(command: AssistantCommand): VideoRequest? = with(VideoAssistantContract) {
            when (command.functionId) {
                OPEN_FEED -> {
                    val raw = command.arg(PARAM_AUTOPLAY)
                    val choice = VideoAutoplayChoice.fromArg(raw)
                    if (raw != null && choice == null) null else OpenFeed(choice?.enabled)
                }
                SET_AUTOPLAY -> VideoAutoplayChoice.fromArg(command.arg(PARAM_AUTOPLAY))?.let { SetAutoplay(it.enabled) }
                else -> null
            }
        }
    }
}
