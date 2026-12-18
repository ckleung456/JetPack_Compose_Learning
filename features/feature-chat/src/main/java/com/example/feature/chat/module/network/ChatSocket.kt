package com.example.feature.chat.module.network

import com.example.feature.chat.model.domain.ConnectionState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** One WebSocket connection to the chat server. Reconnecting is up to the caller ([ChatConnectionManager]). */
interface ChatSocket {
    val state: StateFlow<ConnectionState>

    /** Text frames from the server. */
    val incoming: Flow<String>

    /** Opens the connection if it isn't open or opening. Does nothing when no server URL is configured. */
    fun connect()

    fun disconnect()

    /** Queues [text] for sending. False when not connected or the socket's buffer is full. */
    fun send(text: String): Boolean
}
