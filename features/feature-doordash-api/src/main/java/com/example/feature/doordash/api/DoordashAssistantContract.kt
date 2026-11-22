package com.example.feature.doordash.api

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.CommonParams

/** The assistant functions the DoorDash feature offers: their ids and parameter names. */
object DoordashAssistantContract {
    const val REFRESH = "refresh_restaurants"
    const val OPEN = "open_restaurant"
    const val SET_LIKED = "set_restaurant_liked"

    const val PARAM_NAME = "name"
    const val PARAM_LIKED = "liked"
}

/** A typed DoorDash assistant call. [toCommand] and [from] are the only places its arguments are named. */
sealed interface DoordashRequest {
    val functionId: String
    val args: Map<String, String>

    fun toCommand(): AssistantCommand = AssistantCommand(functionId, AppDestination.DOORDASH, args)

    data object Refresh : DoordashRequest {
        override val functionId get() = DoordashAssistantContract.REFRESH
        override val args get() = emptyMap<String, String>()
    }

    data class Open(val name: String) : DoordashRequest {
        override val functionId get() = DoordashAssistantContract.OPEN
        override val args get() = mapOf(DoordashAssistantContract.PARAM_NAME to name)
    }

    data class SetLiked(val name: String, val liked: Boolean) : DoordashRequest {
        override val functionId get() = DoordashAssistantContract.SET_LIKED
        override val args get() = mapOf(
            DoordashAssistantContract.PARAM_NAME to name,
            DoordashAssistantContract.PARAM_LIKED to if (liked) CommonParams.LIKED_TRUE else CommonParams.LIKED_FALSE,
        )
    }

    companion object {
        fun from(command: AssistantCommand): DoordashRequest? = with(DoordashAssistantContract) {
            when (command.functionId) {
                REFRESH -> Refresh
                OPEN -> command.arg(PARAM_NAME)?.let(::Open)
                SET_LIKED -> command.arg(PARAM_NAME)?.let { SetLiked(it, liked = command.arg(PARAM_LIKED) != CommonParams.LIKED_FALSE) }
                else -> null
            }
        }
    }
}
