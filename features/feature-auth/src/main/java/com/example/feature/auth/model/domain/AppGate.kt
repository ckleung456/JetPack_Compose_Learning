package com.example.feature.auth.model.domain

import com.example.auth.mode.AppMode
import com.example.domain.Error

sealed interface AppGate {
    data object Loading : AppGate

    /** Mode not chosen: ask "Have you started the local server?". [isChecking]: the user said yes, checking it. */
    data class ChooseMode(val serverUrl: String, val isChecking: Boolean) : AppGate

    /**
     * The user said yes, but [serverUrl] doesn't answer, or [insecure]: answers but can't be verified (pinning or
     * certificate check failed). Retry, or continue without the server.
     */
    data class ServerUnreachable(val serverUrl: String, val insecure: Boolean = false) : AppGate

    /** Server mode and signed out: sign in or register. */
    data object SignIn : AppGate

    data class App(val mode: AppMode) : AppGate
}

enum class ServerCheck { IDLE, CHECKING, UNREACHABLE, INSECURE }

sealed interface ServerModeError : Error {
    /** [insecure]: it answered, but couldn't be verified. */
    data class Unreachable(val serverUrl: String, val insecure: Boolean = false) : ServerModeError

    data object NotAServerModeCommand : ServerModeError

    /** No-server mode was asked for in staging or release, which always use the server. */
    data object ServerOnly : ServerModeError
}
