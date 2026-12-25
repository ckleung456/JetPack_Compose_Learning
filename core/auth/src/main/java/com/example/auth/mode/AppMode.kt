package com.example.auth.mode

import kotlinx.coroutines.flow.Flow

/**
 * Whether the app runs against the relay server (accounts, sign in) or without it (the old local flow: no sign in,
 * chat with a random install id). Asked on first launch, changed from Settings or the assistant.
 */
enum class AppMode {
    /** Not chosen yet: the app asks "Have you started the local server?". */
    UNSET,

    /** No server: no sign in; chat uses a local identity and stays offline unless an anonymous server runs. */
    LOCAL,

    /** With the relay server: sign in or register, then the app. */
    SERVER,
}

/** Read-only view of the mode for features (chat picks its identity from it). */
interface AppModeProvider {
    /** The saved mode; emits on every change. */
    val mode: Flow<AppMode>
}

/**
 * Runs when the mode changes between [AppMode.LOCAL] and [AppMode.SERVER]. The two modes use different identities,
 * so features drop what they stored under the old one (chat clears its rooms and messages).
 */
fun interface ModeChangeHook {
    suspend fun onModeChanged(from: AppMode, to: AppMode)
}
