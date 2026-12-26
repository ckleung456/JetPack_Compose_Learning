package com.example.feature.chat.module.network

import com.example.auth.model.SessionState
import com.example.auth.mode.AppMode
import com.example.feature.chat.FakeAppMode
import com.example.push.PushToken
import com.example.push.PushTokenRepository
import com.example.push.PushType
import com.example.feature.chat.FakeAccount
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.FakeChatSocket
import com.example.feature.chat.model.domain.ConnectionState
import com.example.feature.chat.module.domain.ChatSyncHandler
import com.example.network.connectivity.NetworkMonitor
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ChatConnectionManagerTest {

    private val socket = FakeChatSocket()
    private val foreground = MutableStateFlow(true)
    private val online = MutableStateFlow(true)
    private val account = FakeAccount()
    private val modes = FakeAppMode(AppMode.SERVER)
    private val pushTokens = PushTokenRepository()
    private val repository = FakeChatRepository()
    private var connectedCalls = 0
    private val pushTokensSent = mutableListOf<PushToken?>()

    private val sync = object : ChatSyncHandler {
        override suspend fun processIncoming() = awaitCancellation()
        override suspend fun onConnected(localPushToken: PushToken?) {
            connectedCalls++
            pushTokensSent += localPushToken
        }
    }

    private fun TestScope.start() = ChatConnectionManager(
        socket = socket,
        sync = sync,
        repository = repository,
        foreground = object : AppForegroundMonitor { override val isForeground = foreground },
        network = object : NetworkMonitor { override val isOnline = online },
        sessions = account,
        modes = modes,
        pushTokens = pushTokens,
        scope = backgroundScope,
    ).start().also { runCurrent() }

    @Test
    fun `connects in the foreground and introduces the device`() = runTest {
        start()

        assertEquals(ConnectionState.CONNECTED, socket.state.value)
        assertEquals(1, connectedCalls)
    }

    @Test
    fun `does not connect while signed out`() = runTest {
        account.state.value = SessionState.SignedOut
        start()
        advanceTimeBy(ChatConnectionManager.BACKGROUND_GRACE_MS * 2)

        assertEquals(0, socket.connectCalls)
    }

    @Test
    fun `without the server it connects with nobody signed in, and resends a new push token`() = runTest {
        modes.state.value = AppMode.LOCAL
        account.state.value = SessionState.SignedOut
        start()
        assertEquals(ConnectionState.CONNECTED, socket.state.value)

        pushTokens.onNewToken(PushType.FCM, "fcm-token")
        runCurrent()

        assertEquals(listOf(null, PushToken(PushType.FCM, "fcm-token")), pushTokensSent)
    }

    @Test
    fun `with the server it never sends the push token on the socket`() = runTest {
        pushTokens.onNewToken(PushType.FCM, "fcm-token")
        start()

        assertEquals(listOf<PushToken?>(null), pushTokensSent)
    }

    @Test
    fun `does not connect before a mode is chosen`() = runTest {
        modes.state.value = AppMode.UNSET
        start()
        advanceTimeBy(ChatConnectionManager.BACKGROUND_GRACE_MS * 2)

        assertEquals(0, socket.connectCalls)
    }

    @Test
    fun `signing out disconnects at once, without the grace period`() = runTest {
        start()
        account.state.value = SessionState.SignedOut
        runCurrent()

        assertEquals(ConnectionState.DISCONNECTED, socket.state.value)
    }

    @Test
    fun `reconnects after the server closes the socket for an expired token`() = runTest {
        start()
        // A 4401 close looks like any drop to the manager; the next connect carries a refreshed token.
        socket.state.value = ConnectionState.DISCONNECTED
        runCurrent()
        advanceTimeBy(ChatConnectionManager.backoffMs(0, Random(0)).coerceAtLeast(1_300) + 1)

        assertEquals(ConnectionState.CONNECTED, socket.state.value)
        assertEquals(2, connectedCalls)
    }

    @Test
    fun `disconnects only after the background grace period`() = runTest {
        start()
        foreground.value = false
        advanceTimeBy(ChatConnectionManager.BACKGROUND_GRACE_MS - 100)
        assertEquals(ConnectionState.CONNECTED, socket.state.value)

        advanceTimeBy(200)
        assertEquals(ConnectionState.DISCONNECTED, socket.state.value)
    }

    @Test
    fun `a quick trip to the background keeps the connection`() = runTest {
        start()
        foreground.value = false
        advanceTimeBy(1_000)
        foreground.value = true
        advanceTimeBy(ChatConnectionManager.BACKGROUND_GRACE_MS * 2)

        assertEquals(ConnectionState.CONNECTED, socket.state.value)
        assertEquals(1, socket.connectCalls)
    }

    @Test
    fun `does not connect while offline`() = runTest {
        online.value = false
        start()
        advanceTimeBy(ChatConnectionManager.BACKGROUND_GRACE_MS * 2)

        assertEquals(0, socket.connectCalls)
    }

    @Test
    fun `reconnects with backoff after the connection drops`() = runTest {
        start()
        socket.onConnect = { socket.state.value = ConnectionState.DISCONNECTED } // server unreachable now
        socket.state.value = ConnectionState.DISCONNECTED
        runCurrent()
        assertEquals(1, socket.connectCalls)

        advanceTimeBy(ChatConnectionManager.backoffMs(0, Random(0)).coerceAtLeast(1_300) + 1)
        assertTrue(socket.connectCalls >= 2)
    }

    @Test
    fun `backoff doubles and is capped at a minute plus jitter`() {
        val noJitter = object : Random() {
            override fun nextBits(bitCount: Int) = 0
        }
        assertEquals(1_000L, ChatConnectionManager.backoffMs(0, noJitter))
        assertEquals(2_000L, ChatConnectionManager.backoffMs(1, noJitter))
        assertEquals(60_000L, ChatConnectionManager.backoffMs(20, noJitter))
        assertTrue(ChatConnectionManager.backoffMs(20) <= 78_000L)
    }
}
