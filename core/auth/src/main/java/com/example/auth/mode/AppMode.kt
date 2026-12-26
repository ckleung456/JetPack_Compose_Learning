package com.example.auth.mode

import kotlinx.coroutines.flow.Flow

enum class AppMode {
    /** Not chosen yet: the app asks "Have you started the local server?". */
    UNSET,

    /** No server: no sign in; chat uses a local identity and stays offline unless an anonymous server runs. */
    LOCAL,

    /** With the relay server: sign in or register, then the app. */
    SERVER,
}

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
