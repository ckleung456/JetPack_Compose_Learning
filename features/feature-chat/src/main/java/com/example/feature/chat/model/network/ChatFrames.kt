package com.example.feature.chat.model.network

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

const val PROTOCOL_VERSION = 5

/** The first version whose server answers joins and leaves ([ServerFrame.JoinResult], [ServerFrame.LeaveResult]). */
const val PROTOCOL_V4 = 4

/*
 * Wire protocol with the chat relay server (server/chat-relay). Every frame is a JSON object whose "type" field picks
 * the frame. Version 2: the socket is opened with the account's access token (Authorization header), so the server
 * takes the user id and name from the account; messages carry a per-room sequence number [ServerFrame.Msg.seq] that
 * orders them and is the sync cursor. Unknown frame types and fields are ignored, so either side can add to the protocol.
 *
 * Version 3: the hello says which install this is ([ClientFrame.Hello.deviceId]); each room of a sync ends with
 * [ServerFrame.SyncDone]; [ClientFrame.History] loads what a truncated sync left out; and in large rooms the server
 * sends [ServerFrame.RoomHint] instead of messages, except for the room the app has on screen ([ClientFrame.Focus]).
 *
 * Version 4: the server answers the hello with [ServerFrame.Welcome]. Then [ClientFrame.Join] and [ClientFrame.Leave]
 * carry a `reqId` and are answered ([ServerFrame.JoinResult], [ServerFrame.LeaveResult], or an error with that
 * `reqId`), so the app only treats a membership change as done once the server has it. An older server sends no
 * welcome; the app then sends joins and leaves without a `reqId` and counts them done once sent, as in version 3 (the
 * next hello settles the server). A frame that fails on a v4 server is answered with an `internal` error carrying its
 * `reqId`, or for a `send` the message `id`.
 *
 * Version 5: [ServerFrame.Resync]. With several server instances, a live message can be lost between them (it is
 * always stored first). This app moves a room's watermark on live messages, so it may already be past one it missed;
 * the server then says which rooms to sync again and from which seq. An older app gets a [ServerFrame.RoomHint] per
 * message instead.
 */

/** Frames the app sends. */
@Serializable
sealed interface ClientFrame {

    /**
     * First frame on every connection. [rooms] replaces the server's list of rooms this user is in. [userId] and [name]
     * are only read by a server in anonymous mode; an authenticated socket gets both from the account. [deviceId] lets
     * the server push to this user's other installs while this one is connected.
     */
    @Serializable
    @SerialName("hello")
    data class Hello(
        val userId: String,
        val name: String,
        val rooms: List<RoomDto>,
        val v: Int = PROTOCOL_VERSION,
        val deviceId: String? = null,
    ) : ClientFrame

    /** With a [reqId], the server answers with [ServerFrame.JoinResult] once the membership is stored. */
    @Serializable
    @SerialName("join")
    data class Join(val roomId: String, val roomName: String, val reqId: String? = null) :
        ClientFrame

    /** With a [reqId], the server answers with [ServerFrame.LeaveResult] once the membership is removed. */
    @Serializable
    @SerialName("leave")
    data class Leave(val roomId: String, val reqId: String? = null) : ClientFrame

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

    /** Up to [limit] messages before [beforeSeq], answered by [ServerFrame.HistoryResult]. */
    @Serializable
    @SerialName("history")
    data class History(
        val reqId: String,
        val roomId: String,
        val beforeSeq: Long,
        val limit: Int? = null
    ) : ClientFrame

    /** The room on screen ([roomId]), or none (null): that room gets full messages even when it is large. */
    @Serializable
    @SerialName("focus")
    data class Focus(val roomId: String?) : ClientFrame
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
        /** Position in the room: strictly increasing (may skip). Null only from a protocol v1 server. */
        val seq: Long? = null,
        /** The sender's account has been deleted since (in syncs and history): shown with "Deleted user". */
        val senderDeleted: Boolean = false,
    ) : ServerFrame

    /** The server stored message [id] at [sentAt]. */
    @Serializable
    @SerialName("ack")
    data class Ack(val id: String, val sentAt: Long, val seq: Long? = null) : ServerFrame

    @Serializable
    @SerialName("search_result")
    data class SearchResult(val reqId: String, val rooms: List<RoomDto>) : ServerFrame

    /** [created] is false when the room already existed; [room] is then the existing room. */
    @Serializable
    @SerialName("create_result")
    data class CreateResult(val reqId: String, val created: Boolean, val room: RoomDto) :
        ServerFrame

    /** Answers a hello that said v >= 4: the server's protocol version [v]. */
    @Serializable
    @SerialName("welcome")
    data class Welcome(val v: Int) : ServerFrame

    /** The server stored the membership of a [ClientFrame.Join] that carried [reqId]. */
    @Serializable
    @SerialName("join_result")
    data class JoinResult(val reqId: String, val room: RoomDto) : ServerFrame

    /** The server removed the membership of a [ClientFrame.Leave] that carried [reqId]. */
    @Serializable
    @SerialName("leave_result")
    data class LeaveResult(val reqId: String, val roomId: String) : ServerFrame

    @Serializable
    @SerialName("error")
    data class Error(
        val reqId: String? = null,
        /** The message a `send` error is about (e.g. [CODE_RATE_LIMITED], or `internal` when storing it failed). */
        val id: String? = null,
        val code: String,
        val message: String? = null,
        val retryAfterMs: Long? = null,
    ) : ServerFrame {
        companion object {
            /** A send over the message limit; a join, create or send of a new room over the hourly room limit. */
            const val CODE_RATE_LIMITED = "rate_limited"

            /** A join, create or send would put the account in more rooms than the server allows. */
            const val CODE_TOO_MANY_ROOMS = "too_many_rooms"
        }
    }

    /**
     * Ends one room of a sync: this connection has the room's messages up to [upToSeq]. When [truncated], more were
     * missed than a sync returns, and the ones before [oldestSeq] were left out (load them with [ClientFrame.History]).
     */
    @Serializable
    @SerialName("sync_done")
    data class SyncDone(
        val roomId: String,
        val upToSeq: Long,
        val truncated: Boolean = false,
        val oldestSeq: Long? = null,
        /** Accounts that were in the room and have been deleted: their stored messages get the "Deleted user" label. */
        val deletedSenders: List<String> = emptyList(),
    ) : ServerFrame

    /** Messages before a seq, oldest first; [hasMore] when there are older ones still. */
    @Serializable
    @SerialName("history_result")
    data class HistoryResult(
        val reqId: String,
        val roomId: String,
        val messages: List<Msg>,
        val hasMore: Boolean,
    ) : ServerFrame

    /**
     * Account [userId] was deleted. Its messages stay, under the name they were sent with, and are shown with
     * "Deleted user". Sent to the connected members of its rooms; the others learn it from [SyncDone.deletedSenders].
     */
    @Serializable
    @SerialName("user_deleted")
    data class UserDeleted(val userId: String) : ServerFrame

    /** A large room the app isn't showing has messages up to [seq]; fetch them with a sync. */
    @Serializable
    @SerialName("room_hint")
    data class RoomHint(val roomId: String, val seq: Long) : ServerFrame

    /** v5: live messages in these rooms, from [ResyncRoom.fromSeq] on, may not have arrived; sync them again. */
    @Serializable
    @SerialName("resync")
    data class Resync(val rooms: List<ResyncRoom>) : ServerFrame
}

@Serializable
data class ResyncRoom(val roomId: String, val fromSeq: Long)

@Serializable
data class RoomDto(val roomId: String, val roomName: String)

/**
 * Where to resume a room: after [sinceSeq] (v2), or after the server time [since] for messages stored before sequence
 * numbers existed. The server uses [sinceSeq] when it is set.
 */
@Serializable
data class SyncCursor(val roomId: String, val since: Long? = null, val sinceSeq: Long? = null)
