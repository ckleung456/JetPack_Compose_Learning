package com.example.feature.auth.model.domain

/** Whether the server can be reached, as the sign-in screens show it. */
enum class ServerConnection {
    CHECKING,
    REACHABLE,
    UNREACHABLE,

    /** It answered, but couldn't be verified (pinning or certificate check failed). Shown like [UNREACHABLE]. */
    INSECURE,
}

/**
 * [checkFirst]: check the server right away (a screen opening, Retry). False after a request already failed for lack
 * of a connection: start as unreachable and wait for the network to come back.
 */
data class ServerConnectionInput(val checkFirst: Boolean)
