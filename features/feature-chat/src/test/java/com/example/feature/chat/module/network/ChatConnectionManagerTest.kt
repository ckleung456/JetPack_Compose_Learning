package com.example.feature.chat.module.network

import com.example.feature.chat.FakeChatSocket
import com.example.feature.chat.model.domain.ConnectionState
import com.example.feature.chat.module.domain.ChatSyncHandler
import com.example.network.connectivity.NetworkMonitor
import com.example.push.PushTokenRepository
import com.example.push.PushType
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
    private val tokens = PushTokenRepository()
    private val connectedCalls = mutableListOf<Pair<String?, String?>>()

    private val sync = object : ChatSyncHandler {
        override suspend fun processIncoming() = awaitCancellation()
        override suspend fun onConnected(pushProvider: String?, pushToken: String?) {
            connectedCalls += pushProvider to pushToken
        }
    }

    private fun TestScope.start() = ChatConnectionManager(
        socket = socket,
        sync = sync,
        foreground = object : AppForegroundMonitor { override val isForeground = foreground },
        network = object : NetworkMonitor { override val isOnline = online },
        pushTokens = tokens,
        scope = backgroundScope,
    ).start().also { runCurrent() }

    @Test
    fun `connects in the foreground and introduces the device with its push token`() = runTest {
        tokens.onNewToken(PushType.FCM, "tok")
        start()

        assertEquals(ConnectionState.CONNECTED, socket.state.value)
        assertEquals(listOf<Pair<String?, String?>>("fcm" to "tok"), connectedCalls)
    }

    @Test
    fun `re-registers when the push token changes while connected`() = runTest {
        start()
        tokens.onNewToken(PushType.HMS, "new")
        runCurrent()

        assertEquals("hms" to "new", connectedCalls.last())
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
