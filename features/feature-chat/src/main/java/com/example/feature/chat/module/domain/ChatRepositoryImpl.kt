package com.example.feature.chat.module.domain

import com.example.auth.data.DeviceIdRepository
import com.example.domain.EmptyResult
import com.example.domain.Result
import com.example.feature.chat.model.di.ChatScope
import com.example.feature.chat.model.domain.BackgroundRoomOutcome
import com.example.feature.chat.model.domain.ChatError
import com.example.push.PushToken
import com.example.feature.chat.model.domain.ChatMessage
import com.example.feature.chat.model.domain.ChatRoom
import com.example.feature.chat.model.domain.ConnectionState
import com.example.feature.chat.model.domain.MessageStatus
import com.example.feature.chat.model.domain.RoomPending
import com.example.feature.chat.model.domain.RoomNames
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.model.local.ChatMessageEntity
import com.example.feature.chat.model.local.ChatRoomEntity
import com.example.feature.chat.model.network.ChatPushPayload
import com.example.feature.chat.model.network.ClientFrame
import com.example.feature.chat.model.network.PROTOCOL_V4
import com.example.feature.chat.model.network.ResyncRoom
import com.example.feature.chat.model.network.ServerFrame
import com.example.feature.chat.model.network.SyncCursor
import com.example.feature.chat.module.local.ChatDao
import com.example.feature.chat.module.local.ChatProfileRepository
import com.example.feature.chat.module.network.ChatMembershipRemote
import com.example.feature.chat.module.network.ChatRemoteDataSource
import com.example.feature.chat.module.sync.PendingRoomsScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds

@Singleton
class ChatRepositoryImpl @Inject constructor(
    private val dao: ChatDao,
    private val remote: ChatRemoteDataSource,
    private val profiles: ChatProfileRepository,
    private val deviceIds: DeviceIdRepository,
    private val clock: ChatClock,
    private val membershipRemote: ChatMembershipRemote,
    private val pendingScheduler: PendingRoomsScheduler,
    @ChatScope private val scope: CoroutineScope,
) : ChatRepository, ChatSyncHandler {
    companion object {
        /** How long to wait for the server's ack before offering a resend. */
        const val ACK_TIMEOUT_MS = 10_000L

        /** Hints for a room within this window become one sync. */
        const val HINT_DEBOUNCE_MS = 500L

        /** How long to wait for the server's welcome after the hello; a server that sends none is older than v4. */
        const val WELCOME_TIMEOUT_MS = 3_000L

        /** What a server that sent no welcome speaks: it doesn't answer joins and leaves. */
        private const val LEGACY_VERSION = 3
    }

    /**
     * The protocol version the server speaks on the current connection: from its welcome, or [LEGACY_VERSION] once
     * [WELCOME_TIMEOUT_MS] passed without one. Null until known (cleared on every new connection).
     */
    private val serverVersion = MutableStateFlow<Int?>(null)

    /** One join or leave per room at a time, so a retry on reconnect and the user's Retry don't both go out. */
    private val roomLocks = ConcurrentHashMap<String, Mutex>()

    private val _updatingRooms = MutableStateFlow<Set<String>>(emptySet())

    /**
     * Orders a background (REST) join or leave against a connection's hello, which replaces the server's list of
     * memberships: a hello built before a REST call finished would undo it.
     */
    private val membershipOrder = Mutex()
    override val updatingRooms: StateFlow<Set<String>> = _updatingRooms.asStateFlow()

    /** The room on screen, told to the server now and again on every connection. */
    @Volatile
    private var focusedRoom: String? = null

    /**
     * Rooms synced on the current connection (their [ServerFrame.SyncDone] came). From then on the socket carries
     * every new message of the room, so live messages move the room's watermark too.
     */
    private val syncedOnConnection: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Rooms with a hint-triggered sync waiting, and the lowest seq hinted for each. */
    private val pendingHints = ConcurrentHashMap<String, Long>()

    override val connectionState: StateFlow<ConnectionState> get() = remote.connectionState

    override fun observeRooms(): Flow<List<ChatRoom>> =
        dao.observeRooms().map { rooms -> rooms.map { it.toDomain() } }

    override fun observeRoom(roomId: String): Flow<ChatRoom?> =
        dao.observeRoom(roomId).map { it?.toDomain() }

    override fun observeTotalUnread(): Flow<Int> = dao.observeTotalUnread().distinctUntilChanged()

    override fun observeMessages(roomId: String, limit: Int): Flow<List<ChatMessage>> =
        dao.observeMessages(roomId, limit).map { messages -> messages.map { it.toDomain() } }

    override suspend fun createRoom(name: String): Result<RoomSummary, ChatError> {
        if (!RoomNames.isValid(name)) return Result.Error(ChatError.InvalidName)
        val roomName = RoomNames.clean(name)
        val roomId = RoomNames.toRoomId(roomName)
        dao.getRoom(roomId)?.let { return Result.Error(ChatError.NameTaken(it.toSummary())) }

        val reply = remote.request(
            build = { reqId ->
                ClientFrame.Create(
                    reqId = reqId,
                    roomId = roomId,
                    roomName = roomName
                )
            },
            match = { reqId, frame -> (frame as? ServerFrame.CreateResult)?.takeIf { it.reqId == reqId } },
        )
        return when (reply) {
            is Result.Error -> reply
            is Result.Success -> {
                val room = reply.data.room.toSummary()
                if (!reply.data.created) {
                    Result.Error(ChatError.NameTaken(room))
                } else {
                    dao.insertRoom(
                        ChatRoomEntity(
                            roomId = room.roomId,
                            roomName = room.roomName,
                            joinedAt = clock.now()
                        )
                    )
                    Result.Success(room)
                }
            }
        }
    }

    override suspend fun joinRoom(room: RoomSummary): EmptyResult<ChatError> =
        updating(room.roomId) {
            joinLocked(room)
        }.also { scheduleIfPending(room.roomId) }

    private suspend fun joinLocked(room: RoomSummary): EmptyResult<ChatError> = run {
        val existing = dao.getRoom(room.roomId)
        // Already joined (or joined by a retry that held the lock first).
        if (existing != null && existing.pending == null) return@run Result.Success(Unit)
        // Stored first, so a join the server doesn't confirm stays on the device as pending, for the user to retry.
        // A room whose leave is pending is still a member on the server; joining it again keeps it.
        if (existing == null) {
            dao.insertRoom(
                ChatRoomEntity(
                    roomId = room.roomId,
                    roomName = room.roomName,
                    joinedAt = clock.now(),
                    pending = RoomPending.JOIN,
                )
            )
        }
        val answers = answersMemberships() ?: return@run Result.Error(ChatError.NotConnected)
        if (answers) {
            val reply = remote.request(
                build = { reqId ->
                    ClientFrame.Join(
                        roomId = room.roomId,
                        roomName = room.roomName,
                        reqId = reqId
                    )
                },
                match = { reqId, frame -> (frame as? ServerFrame.JoinResult)?.takeIf { it.reqId == reqId } },
            )
            if (reply is Result.Error) return@run reply
        } else if (!remote.send(ClientFrame.Join(roomId = room.roomId, roomName = room.roomName))) {
            // An older server: sent is as sure as it gets (the next hello carries the room either way).
            return@run Result.Error(ChatError.NotConnected)
        }
        dao.setPending(room.roomId, null)
        // Catches up on the room's history (or what was missed, for a room kept from a pending leave). If this frame
        // is lost, the next connection's sync covers the room.
        dao.getRoom(room.roomId)?.let { remote.send(ClientFrame.Sync(listOf(syncCursor(it)))) }
        Result.Success(Unit)
    }

    override suspend fun searchRooms(query: String): Result<List<RoomSummary>, ChatError> {
        val q = RoomNames.clean(query)
        if (q.isEmpty()) return Result.Success(emptyList())
        val local = dao.getRooms().filter { it.roomName.contains(q, ignoreCase = true) }
            .map { it.toSummary() }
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
        val room =
            dao.getRoom(roomId) ?: return Result.Error(ChatError.Rejected("Not in room $roomId"))
        if (room.pending == RoomPending.JOIN) return Result.Error(ChatError.NotJoined)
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
        if (dao.updateStatusIf(
                messageId,
                expected = MessageStatus.FAILED,
                status = MessageStatus.SENDING
            ) == 0
        ) {
            return Result.Success(Unit) // already sending or sent
        }
        return transmit(message, room.roomName)
    }

    override suspend fun markRead(roomId: String) = dao.markRead(roomId)

    override suspend fun deleteRoom(roomId: String): EmptyResult<ChatError> = updating(roomId) {
        // Gone already (or left by a retry that held the lock first).
        val room = dao.getRoom(roomId) ?: return@updating Result.Success(Unit)
        if (room.pending == RoomPending.JOIN) {
            // The server never confirmed the join, so there is nothing to leave there: the hello leaves the room out,
            // so the next connection drops it on the server too, should the join have got through after all.
            dao.deleteRoom(roomId)
            return@updating Result.Success(Unit)
        }
        // Kept until the server confirms, so a leave that doesn't go through stays pending, to be retried.
        dao.setPending(roomId, RoomPending.LEAVE)
        val answers = answersMemberships() ?: return@updating Result.Error(ChatError.NotConnected)
        if (answers) {
            val reply = remote.request(
                build = { reqId -> ClientFrame.Leave(roomId = roomId, reqId = reqId) },
                match = { reqId, frame -> (frame as? ServerFrame.LeaveResult)?.takeIf { it.reqId == reqId } },
            )
            if (reply is Result.Error) return@updating reply
        } else if (!remote.send(ClientFrame.Leave(roomId))) {
            return@updating Result.Error(ChatError.NotConnected)
        }
        dao.deleteRoom(roomId)
        Result.Success(Unit)
    }.also { scheduleIfPending(roomId) }

    override suspend fun pendingRooms(): List<RoomSummary> =
        dao.getRooms().filter { it.pending != null }.map { it.toSummary() }

    override suspend fun schedulePendingInBackground() {
        if (dao.getRooms().any { it.pending != null }) pendingScheduler.schedule()
    }

    override suspend fun finishPendingInBackground(roomId: String): BackgroundRoomOutcome =
        updating(roomId) {
            // Settled meanwhile (by the socket, or the user's Retry).
            val room = dao.getRoom(roomId) ?: return@updating BackgroundRoomOutcome.DONE
            val pending = room.pending ?: return@updating BackgroundRoomOutcome.DONE
            membershipOrder.withLock {
                val outcome = when (pending) {
                    RoomPending.JOIN -> membershipRemote.join(room.toSummary())
                    RoomPending.LEAVE -> membershipRemote.leave(roomId)
                }
                if (outcome != BackgroundRoomOutcome.DONE) return@withLock outcome
                when (pending) {
                    RoomPending.JOIN -> {
                        dao.setPending(roomId, null)
                        // Connected meanwhile (its hello left the room out): tell this connection too, and catch up.
                        if (remote.send(
                                ClientFrame.Join(
                                    roomId = room.roomId,
                                    roomName = room.roomName
                                )
                            )
                        ) {
                            dao.getRoom(roomId)
                                ?.let { remote.send(ClientFrame.Sync(listOf(syncCursor(it)))) }
                        }
                    }

                    RoomPending.LEAVE -> {
                        dao.deleteRoom(roomId)
                        // Connected meanwhile (its hello still had the room): tell this connection too.
                        remote.send(ClientFrame.Leave(roomId))
                    }
                }
                outcome
            }
        }

    /** A join or leave that didn't go through: finish it in the background once there is a network. */
    private suspend fun scheduleIfPending(roomId: String) {
        if (dao.getRoom(roomId)?.pending != null) pendingScheduler.schedule()
    }

    /**
     * Whether the server answers joins and leaves (v4), waiting for its welcome if the connection is new; null when
     * there is no connection.
     */
    private suspend fun answersMemberships(): Boolean? {
        if (remote.connectionState.value != ConnectionState.CONNECTED) return null
        val version =
            withTimeoutOrNull(WELCOME_TIMEOUT_MS.milliseconds) { serverVersion.first { it != null } }
        return (version ?: LEGACY_VERSION) >= PROTOCOL_V4
    }

    /** Runs [block] holding the room's lock, with the room in [updatingRooms] meanwhile. */
    private suspend fun <T> updating(roomId: String, block: suspend () -> T): T {
        val lock = roomLocks.computeIfAbsent(roomId) { Mutex() }
        return lock.withLock {
            _updatingRooms.update { it + roomId }
            try {
                block()
            } finally {
                _updatingRooms.update { it - roomId }
            }
        }
    }

    // A pushed message never moves the room's watermark: pushes can be coalesced or arrive out of order, so the
    // messages before it may still be missing. A room being left keeps its messages but doesn't notify.
    override suspend fun onPushMessage(payload: ChatPushPayload): ChatMessage? {
        val stored = storeIncoming(payload.toFrame()) ?: return null
        if (dao.getRoom(stored.roomId)?.pending != RoomPending.LEAVE) return stored.toDomain()
        // The server still counts this device in the room: a push means a network, so try the leave now.
        pendingScheduler.schedule()
        return null
    }

    override fun focusRoom(roomId: String, visible: Boolean) {
        val focus = when {
            visible -> roomId
            focusedRoom == roomId -> null
            else -> return // another room took the focus meanwhile
        }
        focusedRoom = focus
        // Offline is fine: onConnected tells the next connection.
        remote.send(ClientFrame.Focus(focus))
    }

    override suspend fun loadOlder(roomId: String): Result<Boolean, ChatError> {
        val room = dao.getRoom(roomId) ?: return Result.Success(false)
        val before = room.gapBeforeSeq ?: return Result.Success(false)
        val after = room.gapAfterSeq ?: 0
        val reply = remote.request(
            build = { reqId ->
                ClientFrame.History(
                    reqId = reqId,
                    roomId = roomId,
                    beforeSeq = before,
                    limit = ChatRepository.PAGE_SIZE
                )
            },
            match = { reqId, frame -> (frame as? ServerFrame.HistoryResult)?.takeIf { it.reqId == reqId } },
        )
        return when (reply) {
            is Result.Error -> reply
            is Result.Success -> {
                val page = reply.data
                page.messages.forEach { storeIncoming(it) }
                val lowest = page.messages.mapNotNull { it.seq }.minOrNull()
                // Closed once the page reaches what was stored before the gap, or there is nothing older.
                val closed = !page.hasMore || lowest == null || lowest <= after + 1
                dao.setGapBefore(roomId, if (closed) null else lowest)
                Result.Success(!closed)
            }
        }
    }

    override suspend fun processIncoming() {
        // Messages still "sending" from a previous run will never be acked now.
        dao.replaceStatus(from = MessageStatus.SENDING, to = MessageStatus.FAILED)
        remote.frames.collect { frame ->
            when (frame) {
                is ServerFrame.Msg -> {
                    storeIncoming(frame)
                    frame.seq?.let { advanceIfSynced(frame.roomId, it) }
                }

                is ServerFrame.Ack -> {
                    dao.updateStatusAndTime(frame.id, MessageStatus.SENT, frame.sentAt, frame.seq)
                    dao.getMessage(frame.id)?.let { stored ->
                        dao.updateLastMessage(stored.roomId, frame.sentAt, stored.text)
                        frame.seq?.let { advanceIfSynced(stored.roomId, it) }
                    }
                }

                is ServerFrame.Welcome -> serverVersion.value = frame.v
                is ServerFrame.SyncDone -> onSyncDone(frame)
                is ServerFrame.RoomHint -> onRoomHint(frame)
                is ServerFrame.Resync -> onResync(frame)
                is ServerFrame.UserDeleted -> dao.markSendersDeleted(listOf(frame.userId))
                // Over the send limit, or the server couldn't store it: offer a resend now, not after the ack timeout.
                is ServerFrame.Error -> if (frame.id != null) markFailed(frame.id)

                else -> Unit // replies to requests are picked up by ChatRemoteDataSource.request
            }
        }
    }

    override suspend fun onConnected(localPushToken: PushToken?) {
        syncedOnConnection.clear()
        serverVersion.value =
            null // until this connection's server says (its welcome answers the hello)
        val profile = profiles.current()
        // The memberships the server has confirmed: a pending join isn't one yet, a pending leave still is. The hello
        // replaces the server's list, so it also settles a join or leave whose answer was lost. Built and sent while
        // no background join or leave is in flight, so it can't undo one.
        val rooms = membershipOrder.withLock {
            dao.getRooms().filter { it.pending != RoomPending.JOIN }.also { rooms ->
                remote.send(
                    ClientFrame.Hello(
                        userId = profile.userId,
                        name = profile.displayName,
                        rooms = rooms.map { it.toDto() },
                        deviceId = deviceIds.deviceId(),
                    )
                )
            }
        }
        if (localPushToken != null) {
            remote.send(
                ClientFrame.RegisterPush(
                    provider = localPushToken.type.wireName,
                    token = localPushToken.token
                )
            )
        }
        focusedRoom?.let { remote.send(ClientFrame.Focus(it)) }
        if (rooms.isNotEmpty()) {
            remote.send(ClientFrame.Sync(rooms.map { syncCursor(it) }))
        }
        val welcomed =
            withTimeoutOrNull(WELCOME_TIMEOUT_MS.milliseconds) { serverVersion.first { it != null } }
        if (welcomed == null) serverVersion.compareAndSet(null, LEGACY_VERSION)
        retryPending()
    }

    /**
     * Sends the joins and leaves still pending again, one room at a time. Each outcome is the room's own state: done,
     * or still pending (shown with Retry). Stops at the first one that finds no connection.
     */
    private suspend fun retryPending() {
        for (room in dao.getRooms().filter { it.pending != null }) {
            val result = when (room.pending) {
                RoomPending.JOIN -> joinRoom(room.toSummary())
                RoomPending.LEAVE -> deleteRoom(room.roomId)
                null -> Result.Success(Unit)
            }
            if (result == Result.Error(ChatError.NotConnected)) return
        }
    }

    /**
     * Where a room's sync resumes: from the watermark; until a v3 sync set one, after the highest stored seq; by time
     * for rooms whose messages all predate sequence numbers (from the start for a room with none).
     */
    private suspend fun syncCursor(room: ChatRoomEntity): SyncCursor {
        val seq = room.syncedSeq ?: dao.latestSeq(room.roomId)
        return SyncCursor(
            roomId = room.roomId,
            since = if (seq == null) dao.latestServerTime(room.roomId) ?: 0 else null,
            sinceSeq = seq,
        )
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
        dao.updateStatusIf(
            messageId,
            expected = MessageStatus.SENDING,
            status = MessageStatus.FAILED
        )
    }

    private suspend fun advanceIfSynced(roomId: String, seq: Long) {
        if (roomId in syncedOnConnection) dao.advanceSyncedSeq(roomId, seq)
    }

    /** One room of a sync is complete up to [ServerFrame.SyncDone.upToSeq]; a truncated one leaves a gap behind. */
    private suspend fun onSyncDone(done: ServerFrame.SyncDone) {
        val room = dao.getRoom(done.roomId) ?: return
        if (done.truncated && done.oldestSeq != null) {
            dao.openGap(done.roomId, afterSeq = room.syncedSeq ?: 0, beforeSeq = done.oldestSeq)
        }
        dao.advanceSyncedSeq(done.roomId, done.upToSeq)
        // Labels the copies of their messages this device already had (it missed the user_deleted while offline).
        if (done.deletedSenders.isNotEmpty()) dao.markSendersDeleted(done.deletedSenders)
        syncedOnConnection += done.roomId
    }

    /**
     * A large room has messages up to [ServerFrame.RoomHint.seq]. A burst of hints becomes one sync shortly after the
     * first, resuming before the lowest hinted seq: messages can be stored in a different order than they were
     * numbered, so a hint below the watermark can still be for a message this device doesn't have.
     */
    private suspend fun onRoomHint(hint: ServerFrame.RoomHint) {
        val room = dao.getRoom(hint.roomId) ?: return
        if (hint.seq <= (room.syncedSeq ?: 0) && dao.hasSeq(hint.roomId, hint.seq)) return
        if (pendingHints.putIfAbsent(hint.roomId, hint.seq) != null) {
            pendingHints.merge(hint.roomId, hint.seq) { a, b -> minOf(a, b) }
            return
        }
        scope.launch {
            delay(HINT_DEBOUNCE_MS.milliseconds)
            val lowest = pendingHints.remove(hint.roomId) ?: return@launch
            val synced = dao.getRoom(hint.roomId)?.syncedSeq ?: 0
            remote.send(
                ClientFrame.Sync(
                    listOf(
                        SyncCursor(
                            roomId = hint.roomId,
                            sinceSeq = minOf(synced, lowest - 1)
                        )
                    )
                )
            )
        }
    }

    /**
     * Live messages from [ResyncRoom.fromSeq] on may not have arrived (lost between server instances), and the
     * watermark may already be past them, moved by later live messages. It goes back to just before that seq, and the
     * rooms sync from there in one request; until a room's sync is done, live messages don't move its watermark again.
     */
    private suspend fun onResync(resync: ServerFrame.Resync) {
        val rooms = resync.rooms.mapNotNull { missed ->
            if (dao.getRoom(missed.roomId) == null) return@mapNotNull null
            syncedOnConnection -= missed.roomId
            dao.lowerSyncedSeq(missed.roomId, (missed.fromSeq - 1).coerceAtLeast(0))
            dao.getRoom(missed.roomId)
        }
        if (rooms.isNotEmpty()) remote.send(ClientFrame.Sync(rooms.map { syncCursor(it) }))
    }

    /** Stores a message for a joined room. Returns it if it was new. */
    private suspend fun storeIncoming(frame: ServerFrame.Msg): ChatMessageEntity? {
        if (dao.getRoom(frame.roomId) == null) return null
        val entity = frame.toEntity(profiles.current().userId)
        if (dao.insertMessageAndTouchRoom(entity)) return entity
        // Already stored, from before the sender's account was deleted.
        if (entity.senderDeleted) dao.markSendersDeleted(listOf(entity.senderId))
        // Our own message coming back (e.g. in a sync) after its ack was lost: it did reach the server.
        if (entity.isMine) dao.updateStatusAndTime(
            entity.id,
            MessageStatus.SENT,
            entity.sentAt,
            entity.seq
        )
        return null
    }
}
