package com.example.feature.chat.module.domain

import com.example.domain.EmptyResult
import com.example.domain.Result
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.ChatMessage
import com.example.feature.chat.model.domain.ChatRoom
import com.example.feature.chat.model.domain.ConnectionState
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.model.network.ChatPushPayload
import com.example.push.PushToken
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Rooms and messages: stored locally (Room) and kept in step with the chat server. */
interface ChatRepository {
    val connectionState: StateFlow<ConnectionState>

    fun observeRooms(): Flow<List<ChatRoom>>

    fun observeRoom(roomId: String): Flow<ChatRoom?>

    fun observeTotalUnread(): Flow<Int>

    /** The newest [limit] messages, newest first. */
    fun observeMessages(roomId: String, limit: Int): Flow<List<ChatMessage>>

    /** Creates and joins a room, or fails with [ChatError.NameTaken] if the name is used. Needs a connection. */
    suspend fun createRoom(name: String): Result<RoomSummary, ChatError>

    /** Joins a room. Works offline: the server learns about it on the next connection. */
    suspend fun joinRoom(room: RoomSummary)

    /** Rooms on the server matching [query], plus joined rooms matching it. */
    suspend fun searchRooms(query: String): Result<List<RoomSummary>, ChatError>

    /**
     * Stores the message and sends it. The message is kept even when sending fails; it is then marked
     * [com.example.feature.chat.model.domain.MessageStatus.FAILED] for [resendMessage].
     */
    suspend fun sendMessage(roomId: String, text: String): EmptyResult<ChatError>

    suspend fun resendMessage(messageId: String): EmptyResult<ChatError>

    suspend fun markRead(roomId: String)

    /** Leaves the room and deletes it and its messages from this device. Other members keep it. */
    suspend fun deleteRoom(roomId: String)

    /** Stores a message that arrived by push. Returns it if it is new and for a joined room, else null. */
    suspend fun onPushMessage(payload: ChatPushPayload): ChatMessage?

    /**
     * The room's screen became visible or hidden. While a room is on screen the server sends its messages in full,
     * even in a large room where other rooms only get hints.
     */
    fun focusRoom(roomId: String, visible: Boolean)

    /**
     * Loads a page ([PAGE_SIZE]) of the messages a truncated sync left out, if there are any. Returns whether more
     * are left to load. Needs a connection.
     */
    suspend fun loadOlder(roomId: String): Result<Boolean, ChatError>

    companion object {
        /** Messages per page: what a room screen shows first, and adds each time it is scrolled to the top. */
        const val PAGE_SIZE = 50
    }
}

/** What [com.example.feature.chat.module.network.ChatConnectionManager] drives on the repository. */
interface ChatSyncHandler {
    /** Applies server frames to the local store. Runs until cancelled. */
    suspend fun processIncoming()

    /**
     * Introduces this device on a new connection and catches up on missed messages. With the server, push tokens are
     * registered over REST by the auth feature (PUT /v1/devices); without it, [localPushToken] is sent on the socket
     * (the anonymous v1 path), and this runs again when it changes.
     */
    suspend fun onConnected(localPushToken: PushToken? = null)
}
