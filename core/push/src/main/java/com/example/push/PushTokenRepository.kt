package com.example.push

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The device's current push token, whichever channel it came from. Features that register the device with a
 * server collect [token] and re-register when it changes.
 */
@Singleton
class PushTokenRepository @Inject constructor() {
    private val _token = MutableStateFlow<PushToken?>(null)
    val token: StateFlow<PushToken?> = _token.asStateFlow()

    fun onNewToken(type: PushType, token: String) {
        if (token.isNotBlank()) {
            _token.update {
                PushToken(type = type, token = token)
            }
        }
    }
}
