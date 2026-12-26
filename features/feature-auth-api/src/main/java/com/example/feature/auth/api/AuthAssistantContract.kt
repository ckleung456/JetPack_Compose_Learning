package com.example.feature.auth.api

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand

/** Whether the app uses the relay server. [argValue] is how it travels in an [AssistantCommand]. */
enum class ServerModeChoice(val argValue: String) {
    SERVER("server"), LOCAL("local");

    companion object {
        fun fromArg(value: String?): ServerModeChoice? =
            entries.firstOrNull { it.argValue == value }
    }
}

/** The assistant functions the auth feature offers (run from Settings). */
object AuthAssistantContract {
    /** Switches between the server (sign in) and no server. */
    const val SET_SERVER_MODE = "set_server_mode"

    const val PARAM_MODE = "mode"
}

/** A typed auth assistant call. */
sealed interface AuthRequest {
    val functionId: String
    val args: Map<String, String>

    fun toCommand(): AssistantCommand = AssistantCommand(functionId, AppDestination.SETTINGS, args)

    data class SetServerMode(val mode: ServerModeChoice) : AuthRequest {
        override val functionId get() = AuthAssistantContract.SET_SERVER_MODE
        override val args get() = mapOf(AuthAssistantContract.PARAM_MODE to mode.argValue)
    }

    companion object {
        /** The request a validated command stands for; `null` if it is not an auth call or a value is missing. */
        fun from(command: AssistantCommand): AuthRequest? = when (command.functionId) {
            AuthAssistantContract.SET_SERVER_MODE ->
                ServerModeChoice.fromArg(command.arg(AuthAssistantContract.PARAM_MODE))
                    ?.let { SetServerMode(it) }

            else -> null
        }
    }
}
