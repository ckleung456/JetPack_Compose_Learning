package com.example.feature.chat.module.network

import com.example.feature.chat.model.di.ChatScope
import com.example.feature.chat.model.domain.ConnectionState
import com.example.feature.chat.module.domain.ChatSyncHandler
import com.example.network.connectivity.NetworkMonitor
import com.example.push.PushTokenRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds

/**
 * Keeps the chat socket open while the app is in the foreground and online, and closes it shortly after the app goes
 * to the background. While the socket is closed the server sends pushes (FCM/HMS) instead, so no background socket or
 * foreground service is needed.
 */
@Singleton
class ChatConnectionManager @Inject constructor(
    private val socket: ChatSocket,
    private val sync: ChatSyncHandler,
    private val foreground: AppForegroundMonitor,
    private val network: NetworkMonitor,
    private val pushTokens: PushTokenRepository,
    @ChatScope private val scope: CoroutineScope,
) {
    private val started = AtomicBoolean(false)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        if (!started.compareAndSet(false, true)) return

        scope.launch { sync.processIncoming() }

        scope.launch {
            combine(foreground.isForeground, network.isOnline) { visible, online -> visible && online }
                .distinctUntilChanged()
                // Quick app switches (e.g. to the camera and back) keep the connection.
                .transformLatest { shouldConnect ->
                    if (!shouldConnect) delay(BACKGROUND_GRACE_MS.milliseconds)
                    emit(shouldConnect)
                }
                .distinctUntilChanged()
                .collectLatest { shouldConnect -> if (shouldConnect) stayConnected() else socket.disconnect() }
        }

        // On every (re)connection, and when the push token changes while connected.
        scope.launch {
            combine(socket.state, pushTokens.token) { state, token -> state to token }
                .collectLatest { (state, token) ->
                    if (state == ConnectionState.CONNECTED) sync.onConnected(token?.type?.wireName, token?.token)
                }
        }
    }

    /** Connects and reconnects with exponential backoff until cancelled, then disconnects. */
    private suspend fun stayConnected() {
        var attempt = 0
        try {
            while (true) {
                socket.connect()
                val reached = socket.state.first { it != ConnectionState.CONNECTING }
                if (reached == ConnectionState.CONNECTED) {
                    attempt = 0
                    socket.state.first { it == ConnectionState.DISCONNECTED }
                }
                delay(backoffMs(attempt++).milliseconds)
            }
        } finally {
            socket.disconnect()
        }
    }

    companion object {
        const val BACKGROUND_GRACE_MS = 5_000L
        private const val BASE_BACKOFF_MS = 1_000L
        private const val MAX_BACKOFF_MS = 60_000L

        /** 1s, 2s, 4s ... capped at a minute, with up to 30% jitter so clients don't reconnect in lockstep. */
        internal fun backoffMs(attempt: Int, random: Random = Random): Long {
            val base = min(MAX_BACKOFF_MS, BASE_BACKOFF_MS shl min(attempt, 16))
            return base + (base * 0.3 * random.nextDouble()).toLong()
        }
    }
}
