package com.example.feature.chat.module.network

import com.example.auth.network.isInsecureConnection
import android.util.Log
import com.example.feature.chat.model.domain.ConnectionState
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** [ChatSocket] over OkHttp's WebSocket. Callbacks from a socket that has since been replaced are ignored. */
class OkHttpChatSocket(
    private val client: OkHttpClient,
    private val url: String,
) : ChatSocket {
    companion object {
        private const val TAG = "OkHttpChatSocket"
        private const val NORMAL_CLOSURE = 1000
    }

    private val _state = MutableStateFlow(ConnectionState.DISCONNECTED)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _incoming = MutableSharedFlow<String>(
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.SUSPEND,
    )
    override val incoming: Flow<String> = _incoming.asSharedFlow()

    private val lock = Any()
    private var webSocket: WebSocket? = null

    override fun connect() {
        if (url.isBlank()) {
            Log.w(TAG, "CHAT_RELAY_WS_URL is not set; chat stays offline")
            return
        }
        synchronized(lock) {
            if (webSocket != null) return
            _state.value = ConnectionState.CONNECTING
            webSocket = client.newWebSocket(Request.Builder().url(url).build(), Listener())
        }
    }

    override fun disconnect() {
        synchronized(lock) {
            webSocket?.close(NORMAL_CLOSURE, null)
            webSocket = null
            _state.value = ConnectionState.DISCONNECTED
        }
    }

    override fun send(text: String): Boolean = synchronized(lock) {
        _state.value == ConnectionState.CONNECTED && webSocket?.send(text) == true
    }

    private inner class Listener : WebSocketListener() {
        private fun isCurrent(socket: WebSocket) = synchronized(lock) { webSocket === socket }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (isCurrent(webSocket)) _state.value = ConnectionState.CONNECTED
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            // OkHttp delivers on its reader thread; tryEmit drops only if 256 frames are waiting on a stalled collector.
            if (isCurrent(webSocket) && !_incoming.tryEmit(text)) Log.w(
                TAG,
                "Dropped a frame: collector too slow"
            )
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(NORMAL_CLOSURE, null)
            onGone(webSocket)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = onGone(webSocket)

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val insecure = t.isInsecureConnection()
            if (insecure) {
                Log.w(TAG, "Chat server couldn't be verified: ${t.message}")
            } else {
                Log.i(TAG, "Chat socket failed: ${t.message}")
            }
            onGone(
                webSocket,
                if (insecure) ConnectionState.INSECURE else ConnectionState.DISCONNECTED
            )
        }

        private fun onGone(
            socket: WebSocket,
            state: ConnectionState = ConnectionState.DISCONNECTED
        ) = synchronized(lock) {
            if (this@OkHttpChatSocket.webSocket === socket) {
                this@OkHttpChatSocket.webSocket = null
                _state.value = state
            }
        }
    }
}
