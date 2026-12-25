package com.example.auth.session

/**
 * Something to clean up when the user signs out, contributed to a Hilt set by the feature that owns the data
 * (e.g. chat deletes its rooms and messages, so the next account on this device doesn't see them).
 */
fun interface SignOutHook {
    suspend fun onSignedOut()
}

/** Wall-clock time, replaceable in tests. */
fun interface AuthClock {
    fun now(): Long
}
