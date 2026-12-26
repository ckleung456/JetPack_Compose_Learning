package com.example.push

import android.util.Log
import com.example.shared.lib.di.DispatcherIO
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/**
 * Starts push on app launch: picks the channel for this device and fetches its token into [PushTokenRepository].
 * Later tokens arrive through the messaging services' onNewToken.
 */
@Singleton
class PushManager @Inject constructor(
    private val selector: PushProviderSelector,
    private val tokens: PushTokenRepository,
    @DispatcherIO private val ioDispatcher: CoroutineDispatcher,
) {
    companion object {
        private const val TAG = "PushManager"
    }

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    val token: StateFlow<PushToken?> get() = tokens.token

    /** The active channel, or null when the device has none. Known after [start]. */
    var activeType: PushType? = null
        private set

    fun start() {
        scope.launch {
            val provider = selector.select()
            activeType = provider?.type
            if (provider == null) {
                Log.i(TAG, "No push channel available on this device")
                return@launch
            }
            try {
                provider.fetchToken()?.let { tokens.onNewToken(provider.type, it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not get a ${provider.type} token", e)
            }
        }
    }
}
