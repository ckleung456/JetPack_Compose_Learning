package com.example.push

interface PushProvider {
    val type: PushType

    /** Lower runs first when several providers are usable on a device. */
    val priority: Int

    /** Whether this channel is configured and its services are installed and usable on this device. */
    fun isAvailable(): Boolean

    /** The current token, or null if the channel can't give one right now (it may arrive later via onNewToken). */
    suspend fun fetchToken(): String?
}
