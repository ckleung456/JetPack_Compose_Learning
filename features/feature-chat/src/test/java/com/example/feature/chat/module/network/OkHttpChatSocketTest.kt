package com.example.feature.chat.module.network

import com.example.feature.chat.model.domain.ConnectionState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

/** The chat socket over TLS: a pinned key connects; any other is refused and reported as INSECURE. */
@RunWith(AndroidJUnit4::class) // the socket logs through android.util.Log
class OkHttpChatSocketTest {

    private val tls = PinnedTlsServer()

    @After
    fun tearDown() = tls.server.shutdown()

    private fun settle(socket: OkHttpChatSocket): ConnectionState = runBlocking {
        withTimeout(5_000) { socket.state.first { it != ConnectionState.CONNECTING && it != ConnectionState.DISCONNECTED } }
    }

    @Test
    fun `connects to the pinned key over wss`() {
        tls.server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {}))
        val socket = OkHttpChatSocket(tls.client(pinned = true), tls.config(pinned = true).webSocketUrl)

        socket.connect()

        assertEquals(ConnectionState.CONNECTED, settle(socket))
        socket.disconnect()
    }

    @Test
    fun `a key that isn't pinned leaves it INSECURE, not just disconnected`() {
        val socket = OkHttpChatSocket(tls.client(pinned = false), tls.config(pinned = false).webSocketUrl)

        socket.connect()

        assertEquals(ConnectionState.INSECURE, settle(socket))
        assertEquals(0, tls.server.requestCount)
        // A later attempt starts over.
        socket.disconnect()
        assertEquals(ConnectionState.DISCONNECTED, socket.state.value)
    }
}
