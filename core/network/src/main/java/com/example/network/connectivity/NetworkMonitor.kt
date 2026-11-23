package com.example.network.connectivity

import kotlinx.coroutines.flow.Flow

/**
 * Whether the device can reach the internet. Use it to show an offline state, or to retry failed loads when the
 * connection comes back.
 */
interface NetworkMonitor {
    /** Emits the current state on collection, then each change. */
    val isOnline: Flow<Boolean>
}
