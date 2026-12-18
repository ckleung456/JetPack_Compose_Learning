package com.example.push

import android.util.Log
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds

/** Hands a push payload to every [PushMessageHandler] that accepts it. Used by both messaging services. */
class PushMessageDispatcher @Inject constructor(
    private val handlers: Set<@JvmSuppressWildcards PushMessageHandler>,
) {

    companion object {
        private const val TAG = "PushMessageDispatcher"
        private const val HANDLE_TIMEOUT_MS = 8_000L
    }

    /**
     * Blocks until the handlers finish or [HANDLE_TIMEOUT_MS] passes. The messaging services call this on their own
     * worker thread and the process may be stopped as soon as it returns, so the work must finish inside the call.
     */
    fun dispatchBlocking(data: Map<String, String>) {
        if (data.isEmpty()) return
        runBlocking {
            withTimeoutOrNull(HANDLE_TIMEOUT_MS.milliseconds) { dispatch(data) }
                ?: Log.w(TAG, "Push handling timed out")
        }
    }

    suspend fun dispatch(data: Map<String, String>) {
        handlers.filter { it.canHandle(data) }.forEach { handler ->
            try {
                handler.handle(data)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // One bad payload or handler must not crash the messaging service.
                Log.e(TAG, "Push handler ${handler::class.simpleName} failed", e)
            }
        }
    }
}
