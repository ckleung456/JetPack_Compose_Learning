package com.example.feature.chat.module.domain

import com.example.domain.EmptyResult
import com.example.domain.Result
import com.example.feature.chat.model.di.ChatScope
import com.example.feature.chat.model.domain.ChatError
import com.example.push.PushToken
import com.example.feature.chat.model.domain.ChatMessage
import com.example.feature.chat.model.domain.ChatRoom
import com.example.feature.chat.model.domain.ConnectionState
import com.example.feature.chat.model.domain.MessageStatus
import com.example.feature.chat.model.domain.RoomNames
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.model.local.ChatMessageEntity
import com.example.feature.chat.model.local.ChatRoomEntity
import com.example.feature.chat.model.network.ChatPushPayload
import com.example.feature.chat.model.network.ClientFrame
import com.example.feature.chat.model.network.ServerFrame
import com.example.feature.chat.model.network.SyncCursor
import com.example.feature.chat.module.local.ChatDao
import com.example.feature.chat.module.local.ChatProfileRepository
import com.example.feature.chat.module.network.ChatRemoteDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds

@Singleton
class ChatRepositoryImpl @Inject constructor(
    private val dao: ChatDao,
    private val remote: ChatRemoteDataSource,
    private val profiles: ChatProfileRepository,
    private val clock: ChatClock,
    @ChatScope private val scope: CoroutineScope,
) : ChatRepository, ChatSyncHandler {

    override val connectionState: StateFlow<ConnectionState> get() = remote.connectionState

    override fun observeRooms(): Flow<List<ChatRoom>> =
        dao.observeRooms().map { rooms -> rooms.map { it.toDomain() } }

    override fun observeRoom(roomId: String): Flow<ChatRoom?> =
        dao.observeRoom(roomId).map { it?.toDomain() }

    override fun observeTotalUnread(): Flow<Int> = dao.observeTotalUnread().distinctUntilChanged()

    override fun observeMessages(roomId: String): Flow<List<ChatMessage>> =
        dao.observeMessages(roomId).map { messages -> messages.map { it.toDomain() } }

    override suspend fun createRoom(name: String): Result<RoomSummary, ChatError> {
        if (!RoomNames.isValid(name)) return Result.Error(ChatError.InvalidName)
        val roomName = RoomNames.clean(name)
        val roomId = RoomNames.toRoomId(roomName)
        dao.getRoom(roomId)?.let { return Result.Error(ChatError.NameTaken(it.toSummary())) }

        val reply = remote.request(
            build = { reqId -> ClientFrame.Create(reqId = reqId, roomId = roomId, roomName = roomName) },
            match = { reqId, frame -> (frame as? ServerFrame.CreateResult)?.takeIf { it.reqId == reqId } },
        )
        return when (reply) {
            is Result.Error -> reply
            is Result.Success -> {
                val room = reply.data.room.toSummary()
                if (!reply.data.created) {
                    Result.Error(ChatError.NameTaken(room))
                } else {
                    dao.insertRoom(ChatRoomEntity(roomId = room.roomId, roomName = room.roomName, joinedAt = clock.now()))
                    Result.Success(room)
                }
            }
        }
    }

    override suspend fun joinRoom(room: RoomSummary) {
        val isNew = dao.insertRoom(
            ChatRoomEntity(roomId = room.roomId, roomName = room.roomName, joinedAt = clock.now())
        ) != -1L
        if (!isNew) return
        // Offline is fine: the next connection's hello carries the room and its sync fetches the history.
        if (remote.send(ClientFrame.Join(roomId = room.roomId, roomName = room.roomName))) {
            remote.send(ClientFrame.Sync(listOf(SyncCursor(roomId = room.roomId, since = 0))))
        }
    }

    override suspend fun searchRooms(query: String): Result<List<RoomSummary>, ChatError> {
        val q = RoomNames.clean(query)
        if (q.isEmpty()) return Result.Success(emptyList())
        val local = dao.getRooms().filter { it.roomName.contains(q, ignoreCase = true) }.map { it.toSummary() }
        val reply = remote.request(
            build = { reqId -> ClientFrame.Search(reqId = reqId, q = q) },
            match = { reqId, frame -> (frame as? ServerFrame.SearchResult)?.takeIf { it.reqId == reqId } },
        )
        return when (reply) {
            is Result.Error -> reply
            is Result.Success -> Result.Success(
                (local + reply.data.rooms.map { it.toSummary() }).distinctBy { it.roomId }
            )
        }
    }

    override suspend fun sendMessage(roomId: String, text: String): EmptyResult<ChatError> {
        val body = text.trim()
        val room = dao.getRoom(roomId) ?: return Result.Error(ChatError.Rejected("Not in room $roomId"))
        if (body.isEmpty()) return Result.Success(Unit)
        val profile = profiles.current()
        val message = ChatMessageEntity(
            id = UUID.randomUUID().toString(),
            roomId = roomId,
            senderId = profile.userId,
            senderName = profile.displayName,
            text = body,
            sentAt = clock.now(),
            isMine = true,
            status = MessageStatus.SENDING,
        )
        dao.insertMessageAndTouchRoom(message)
        return transmit(message, room.roomName)
    }

    override suspend fun resendMessage(messageId: String): EmptyResult<ChatError> {
        val message = dao.getMessage(messageId) ?: return Result.Success(Unit)
        val room = dao.getRoom(message.roomId) ?: return Result.Success(Unit)
        if (dao.updateStatusIf(messageId, expected = MessageStatus.FAILED, status = MessageStatus.SENDING) == 0) {
            return Result.Success(Unit) // already sending or sent
        }
        return transmit(message, room.roomName)
    }

    private fun transmit(message: ChatMessageEntity, roomName: String): EmptyResult<ChatError> {
        val sent = remote.send(
            ClientFrame.Send(
                id = message.id,
                roomId = message.roomId,
                roomName = roomName,
                senderName = message.senderName,
                text = message.text,
                sentAt = message.sentAt,
            )
        )
        scope.launch {
            if (!sent) {
                markFailed(message.id)
            } else {
                delay(ACK_TIMEOUT_MS.milliseconds)
                markFailed(message.id)
            }
        }
        return if (sent) Result.Success(Unit) else Result.Error(ChatError.NotConnected)
    }

    /** No-op if the server acked it meanwhile. */
    private suspend fun markFailed(messageId: String) {
        dao.updateStatusIf(messageId, expected = MessageStatus.SENDING, status = MessageStatus.FAILED)
    }

    override suspend fun markRead(roomId: String) = dao.markRead(roomId)

    override suspend fun deleteRoom(roomId: String) {
        dao.deleteRoom(roomId)
        // Best effort: if offline, the next hello's room list drops it on the server.
        remote.send(ClientFrame.Leave(roomId))
    }

    override suspend fun onPushMessage(payload: ChatPushPayload): ChatMessage? =
        storeIncoming(payload.toFrame())?.toDomain()

    override suspend fun processIncoming() {
        // Messages still "sending" from a previous run will never be acked now.
        dao.replaceStatus(from = MessageStatus.SENDING, to = MessageStatus.FAILED)
        remote.frames.collect { frame ->
            when (frame) {
                is ServerFrame.Msg -> storeIncoming(frame)
                is ServerFrame.Ack -> {
                    dao.updateStatusAndTime(frame.id, MessageStatus.SENT, frame.sentAt, frame.seq)
                    dao.getMessage(frame.id)?.let { dao.updateLastMessage(it.roomId, frame.sentAt, it.text) }
                }
                // Over the per-user or per-room send limit: offer a resend now rather than after the ack timeout.
                is ServerFrame.Error -> if (frame.code == ServerFrame.Error.CODE_RATE_LIMITED && frame.id != null) {
                    markFailed(frame.id)
                }
                else -> Unit // replies to requests are picked up by ChatRemoteDataSource.request
            }
        }
    }

    /** Stores a message for a joined room. Returns it if it was new. */
    private suspend fun storeIncoming(frame: ServerFrame.Msg): ChatMessageEntity? {
        if (dao.getRoom(frame.roomId) == null) return null
        val entity = frame.toEntity(profiles.current().userId)
        if (dao.insertMessageAndTouchRoom(entity)) return entity
        // Our own message coming back (e.g. in a sync) after its ack was lost: it did reach the server.
        if (entity.isMine) dao.updateStatusAndTime(entity.id, MessageStatus.SENT, entity.sentAt, entity.seq)
        return null
    }

    override suspend fun onConnected(localPushToken: PushToken?) {
        val profile = profiles.current()
        val rooms = dao.getRooms()
        remote.send(
            ClientFrame.Hello(
                userId = profile.userId,
                name = profile.displayName,
                rooms = rooms.map { it.toDto() },
            )
        )
        if (localPushToken != null) {
            remote.send(ClientFrame.RegisterPush(provider = localPushToken.type.wireName, token = localPushToken.token))
        }
        if (rooms.isNotEmpty()) {
            remote.send(
                ClientFrame.Sync(
                    rooms.map {
                        // By seq when we have one; by time for rooms whose messages all predate sequence numbers.
                        val seq = dao.latestSeq(it.roomId)
                        SyncCursor(
                            roomId = it.roomId,
                            since = if (seq == null) dao.latestServerTime(it.roomId) ?: 0 else null,
                            sinceSeq = seq,
                        )
                    }
                )
            )
        }
    }

    companion object {
        /** How long to wait for the server's ack before offering a resend. */
        const val ACK_TIMEOUT_MS = 10_000L
    }
}
