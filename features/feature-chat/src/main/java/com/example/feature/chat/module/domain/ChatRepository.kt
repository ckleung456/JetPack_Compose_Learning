package com.example.feature.chat.module.domain

import com.example.domain.EmptyResult
import com.example.domain.Result
import com.example.feature.chat.model.domain.BackgroundRoomOutcome
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.ChatMessage
import com.example.feature.chat.model.domain.ChatRoom
import com.example.feature.chat.model.domain.ConnectionState
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.model.network.ChatPushPayload
import com.example.push.PushToken
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface ChatRepository {
    companion object {
        /** Messages per page: what a room screen shows first, and adds each time it is scrolled to the top. */
        const val PAGE_SIZE = 50
    }

    val connectionState: StateFlow<ConnectionState>

    /** Rooms with a join or leave on its way to the server, whoever started it (the user, or a retry on reconnect). */
    val updatingRooms: StateFlow<Set<String>>

    fun observeRooms(): Flow<List<ChatRoom>>

    fun observeRoom(roomId: String): Flow<ChatRoom?>

    fun observeTotalUnread(): Flow<Int>

    /** The newest [limit] messages, newest first. */
    fun observeMessages(roomId: String, limit: Int): Flow<List<ChatMessage>>

    /** Creates and joins a room, or fails with [ChatError.NameTaken] if the name is used. Needs a connection. */
    suspend fun createRoom(name: String): Result<RoomSummary, ChatError>

    /**
     * Joins a room; succeeds once the server confirms (a v4 server), or once the join is sent (an older one, which
     * doesn't answer). When it can't (offline, no answer, an error) the room is kept with
     * [com.example.feature.chat.model.domain.RoomPending.JOIN] and the error returned; it is retried on the next
     * connection, and calling this again retries now. Joining a room whose leave is pending keeps it.
     */
    suspend fun joinRoom(room: RoomSummary): EmptyResult<ChatError>

    /** Rooms on the server matching [query], plus joined rooms matching it. */
    suspend fun searchRooms(query: String): Result<List<RoomSummary>, ChatError>

    /**
     * Stores the message and sends it. The message is kept even when sending fails; it is then marked
     * [com.example.feature.chat.model.domain.MessageStatus.FAILED] for [resendMessage].
     */
    suspend fun sendMessage(roomId: String, text: String): EmptyResult<ChatError>

    suspend fun resendMessage(messageId: String): EmptyResult<ChatError>

    suspend fun markRead(roomId: String)

    /**
     * Leaves the room, then deletes it and its messages from this device; other members keep it. Succeeds once the
     * server confirms the leave (or, with an older server, once it is sent). When it can't, the room is kept with
     * [com.example.feature.chat.model.domain.RoomPending.LEAVE] and the error returned; it is retried on the next
     * connection, and calling this again retries now.
     * A room whose join is pending is only on this device, so it is deleted without asking the server.
     */
    suspend fun deleteRoom(roomId: String): EmptyResult<ChatError>

    /** Rooms whose join or leave the server hasn't confirmed yet. */
    suspend fun pendingRooms(): List<RoomSummary>

    /** Queues the background retry if any room is pending (on app start: one may be left from an earlier run). */
    suspend fun schedulePendingInBackground()

    /**
     * Finishes the room's pending join or leave over REST, without the socket: for the background retry. One at a
     * time with the other joins and leaves of the room; a room no longer pending is [BackgroundRoomOutcome.DONE].
     */
    suspend fun finishPendingInBackground(roomId: String): BackgroundRoomOutcome

    /**
     * Stores a message that arrived by push. Returns it (to notify) if it is new and for a joined room that isn't
     * being left, else null.
     */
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
}

interface ChatSyncHandler {
    /** Applies server frames to the local store. Runs until cancelled. */
    suspend fun processIncoming()

    /**
     * Introduces this device on a new connection, catches up on missed messages, then retries the joins and leaves
     * still pending. With the server, push tokens are
     * registered over REST by the auth feature (PUT /v1/devices); without it, [localPushToken] is sent on the socket
     * (the anonymous v1 path), and this runs again when it changes.
     */
    suspend fun onConnected(localPushToken: PushToken? = null)
}
