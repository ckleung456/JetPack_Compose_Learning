package com.example.feature.chat.module.network

import com.example.feature.chat.module.domain.ChatRepository
import com.example.auth.mode.AppMode
import com.example.auth.mode.AppModeProvider
import com.example.auth.model.SessionState
import com.example.auth.session.SessionStateProvider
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds

/**
 * Keeps the chat socket open while someone is signed in (or always, without the server) and the app is in the foreground and online, and closes it
 * shortly after the app goes to the background (at once on sign out). While the socket is closed the server sends
 * pushes (FCM/HMS/JPush) instead, so no background socket or foreground service is needed.
 *
 * The socket is opened with the account's access token (see ChatModule). When the server closes it because the token
 * expired (code 4401), the reconnect below gets a fresh one: the auth interceptor refreshes a token that is about
 * to expire, and the authenticator refreshes on a 401 during the upgrade.
 */
@Singleton
class ChatConnectionManager @Inject constructor(
    private val socket: ChatSocket,
    private val sync: ChatSyncHandler,
    private val repository: ChatRepository,
    private val foreground: AppForegroundMonitor,
    private val network: NetworkMonitor,
    private val sessions: SessionStateProvider,
    private val modes: AppModeProvider,
    private val pushTokens: PushTokenRepository,
    @ChatScope private val scope: CoroutineScope,
) {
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

    private val started = AtomicBoolean(false)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        if (!started.compareAndSet(false, true)) return

        scope.launch { sync.processIncoming() }
        // A join or leave left pending by an earlier run: finish it in the background, even if the app isn't opened.
        scope.launch { repository.schedulePendingInBackground() }

        scope.launch {
            // With the server: only while signed in. Without it: always (anonymous, as before sign in existed).
            val allowed = combine(modes.mode, sessions.state) { mode, session ->
                mode == AppMode.LOCAL || (mode == AppMode.SERVER && session is SessionState.SignedIn)
            }.distinctUntilChanged()
            combine(
                foreground.isForeground,
                network.isOnline
            ) { visible, online -> visible && online }
                .distinctUntilChanged()
                // Quick app switches (e.g. to the camera and back) keep the connection.
                .transformLatest { shouldConnect ->
                    if (!shouldConnect) delay(BACKGROUND_GRACE_MS.milliseconds)
                    emit(shouldConnect)
                }
                // Signing out (or switching mode) is not delayed: the socket must not outlive the session.
                .combine(allowed) { visible, isAllowed -> visible && isAllowed }
                .distinctUntilChanged()
                .collectLatest { shouldConnect -> if (shouldConnect) stayConnected() else socket.disconnect() }
        }

        // On every (re)connection: hello and catch up. With the server, push tokens go over REST (DeviceRegistrar);
        // without it, on the socket, so this also runs when the token changes.
        scope.launch {
            val localPushToken = modes.mode.flatMapLatest { mode ->
                if (mode == AppMode.LOCAL) pushTokens.token else flowOf(null)
            }
            combine(socket.state, localPushToken) { state, token -> state to token }
                .collectLatest { (state, token) ->
                    if (state == ConnectionState.CONNECTED) sync.onConnected(
                        token
                    )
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
}
