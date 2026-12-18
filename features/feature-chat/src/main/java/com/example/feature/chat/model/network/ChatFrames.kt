package com.example.feature.chat.model.network

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * Wire protocol with the chat relay server (server/chat-relay). Every frame is a JSON object whose "type" field picks
 * the frame. Version 1. Unknown frame types and fields are ignored, so either side can add to the protocol.
 */

/** Frames the app sends. */
@Serializable
sealed interface ClientFrame {

    /** First frame on every connection. [rooms] replaces the server's list of rooms this user is in. */
    @Serializable
    @SerialName("hello")
    data class Hello(val userId: String, val name: String, val rooms: List<RoomDto>, val v: Int = PROTOCOL_VERSION) :
        ClientFrame

    @Serializable
    @SerialName("join")
    data class Join(val roomId: String, val roomName: String) : ClientFrame

    @Serializable
    @SerialName("leave")
    data class Leave(val roomId: String) : ClientFrame

    /** A new message. The server answers with [ServerFrame.Ack] and relays it to the room's other members. */
    @Serializable
    @SerialName("send")
    data class Send(
        val id: String,
        val roomId: String,
        val roomName: String,
        val senderName: String,
        val text: String,
        val sentAt: Long,
    ) : ClientFrame

    @Serializable
    @SerialName("search")
    data class Search(val reqId: String, val q: String) : ClientFrame

    /** Creates a room unless one with the same id exists; see [ServerFrame.CreateResult]. */
    @Serializable
    @SerialName("create")
    data class Create(val reqId: String, val roomId: String, val roomName: String) : ClientFrame

    /** Asks for the messages each room received after its cursor, to catch up after being offline. */
    @Serializable
    @SerialName("sync")
    data class Sync(val rooms: List<SyncCursor>) : ClientFrame

    /** Where to send pushes for this user while the app has no connection. */
    @Serializable
    @SerialName("register_push")
    data class RegisterPush(val provider: String, val token: String) : ClientFrame
}

/** Frames the server sends. */
@Serializable
sealed interface ServerFrame {

    /** A message in a room this user is in. [sentAt] is the server's time. */
    @Serializable
    @SerialName("msg")
    data class Msg(
        val id: String,
        val roomId: String,
        val roomName: String,
        val senderId: String,
        val senderName: String,
        val text: String,
        val sentAt: Long,
    ) : ServerFrame

    /** The server stored message [id] at [sentAt]. */
    @Serializable
    @SerialName("ack")
    data class Ack(val id: String, val sentAt: Long) : ServerFrame

    @Serializable
    @SerialName("search_result")
    data class SearchResult(val reqId: String, val rooms: List<RoomDto>) : ServerFrame

    /** [created] is false when the room already existed; [room] is then the existing room. */
    @Serializable
    @SerialName("create_result")
    data class CreateResult(val reqId: String, val created: Boolean, val room: RoomDto) : ServerFrame

    @Serializable
    @SerialName("error")
    data class Error(val reqId: String? = null, val code: String, val message: String? = null) : ServerFrame
}

@Serializable
data class RoomDto(val roomId: String, val roomName: String)

@Serializable
data class SyncCursor(val roomId: String, val since: Long)

const val PROTOCOL_VERSION = 1
