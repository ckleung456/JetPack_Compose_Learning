package com.example.feature.chat.module.domain

import com.example.feature.chat.FakeMembershipRemote
import com.example.feature.chat.FakePendingRoomsScheduler
import com.example.feature.chat.model.domain.BackgroundRoomOutcome
import kotlinx.coroutines.CompletableDeferred
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.auth.data.DeviceIdRepository
import com.example.domain.Result
import com.example.feature.chat.ChatTestDatabase
import com.example.feature.chat.FakeChatSocket
import com.example.feature.chat.FakeAccount
import com.example.feature.chat.FakePreferencesDataStore
import com.example.feature.chat.ProfileGraph
import com.example.feature.chat.module.local.ChatProfileRepository
import com.example.auth.mode.AppMode
import com.example.push.PushToken
import com.example.push.PushType
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.ConnectionState
import com.example.feature.chat.model.domain.MessageStatus
import com.example.feature.chat.model.domain.RoomPending
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.model.network.ChatPushPayload
import com.example.feature.chat.model.network.ClientFrame
import com.example.feature.chat.model.network.SyncCursor
import com.example.feature.chat.module.network.ChatProtocol
import com.example.feature.chat.module.network.ChatRemoteDataSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.Executor

@RunWith(AndroidJUnit4::class)
class ChatRepositoryImplTest {

    // Direct executors keep Room on the test thread, so virtual time and DB writes stay in step.
    private val direct = Executor { it.run() }
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ChatTestDatabase::class.java)
        .allowMainThreadQueries()
        .setQueryExecutor(direct)
        .setTransactionExecutor(direct)
        .build()
    private val dao = db.chatDao()
    private val socket = FakeChatSocket().apply { state.value = ConnectionState.CONNECTED }
    private val account = FakeAccount()
    private val profiles = ProfileGraph(account = account).profiles
    private val deviceIds = DeviceIdRepository(FakePreferencesDataStore(), FakePreferencesDataStore())
    private val membership = FakeMembershipRemote()
    private val scheduler = FakePendingRoomsScheduler()
    private var now = 1_000L

    @After
    fun tearDown() = db.close()

    /** [welcomed]: as after a v4 server's welcome on this connection; false: nothing heard from the server yet. */
    private fun TestScope.repository(
        profiles: ChatProfileRepository = this@ChatRepositoryImplTest.profiles,
        welcomed: Boolean = true,
    ): ChatRepositoryImpl {
        val repo = ChatRepositoryImpl(
            dao = dao,
            remote = ChatRemoteDataSource(socket, ChatProtocol()),
            profiles = profiles,
            deviceIds = deviceIds,
            clock = { now },
            membershipRemote = membership,
            pendingScheduler = scheduler,
            scope = backgroundScope,
        )
        // Unconfined: frames the fake socket receives are applied before receive() returns.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { repo.processIncoming() }
        if (welcomed) socket.receiveNow("""{"type":"welcome","v":4}""")
        return repo
    }

    private suspend fun ChatRepositoryImpl.joined(roomId: String = "hiking") =
        joinRoom(RoomSummary(roomId, roomId.replaceFirstChar { it.uppercase() }))

    private fun msgJson(
        id: String,
        roomId: String = "hiking",
        sender: String = "alex",
        sentAt: Long = 2_000,
        seq: Long? = null,
    ): String {
        val seqField = seq?.let { ""","seq":$it""" }.orEmpty()
        return """{"type":"msg","id":"$id","roomId":"$roomId","roomName":"Hiking","senderId":"$sender","senderName":"Alex","text":"hello $id","sentAt":$sentAt$seqField}"""
    }

    @Test
    fun `a sent message is SENDING until the server acks it`() = runTest {
        val repo = repository()
        repo.joined()

        repo.sendMessage("hiking", "  hi there ")
        val sent = socket.sentFrames().filterIsInstance<ClientFrame.Send>().single()
        assertEquals("hi there", sent.text)
        assertEquals(MessageStatus.SENDING, dao.getMessage(sent.id)?.status)

        socket.receive("""{"type":"ack","id":"${sent.id}","sentAt":5000}""")
        val stored = dao.getMessage(sent.id)!!
        assertEquals(MessageStatus.SENT, stored.status)
        assertEquals(5_000L, stored.sentAt)
    }

    @Test
    fun `a message without an ack fails after the timeout and can be resent`() = runTest {
        val repo = repository()
        repo.joined()
        repo.sendMessage("hiking", "hi")
        val id = socket.sentFrames().filterIsInstance<ClientFrame.Send>().single().id

        advanceTimeBy(ChatRepositoryImpl.ACK_TIMEOUT_MS + 1)
        assertEquals(MessageStatus.FAILED, dao.getMessage(id)?.status)

        repo.resendMessage(id)
        assertEquals(MessageStatus.SENDING, dao.getMessage(id)?.status)
        assertEquals(2, socket.sentFrames().filterIsInstance<ClientFrame.Send>().count { it.id == id })
    }

    @Test
    fun `sending offline keeps the message, marked failed`() = runTest {
        val repo = repository()
        repo.joined()
        socket.state.value = ConnectionState.DISCONNECTED

        val result = repo.sendMessage("hiking", "hi")
        runCurrent()

        assertEquals(Result.Error(ChatError.NotConnected), result)
        val stored = repo.observeMessages("hiking", Int.MAX_VALUE).first().single()
        assertEquals(MessageStatus.FAILED, stored.status)
        assertEquals("hi", stored.text)
    }

    @Test
    fun `incoming messages are stored once, counted unread, and cleared by markRead`() = runTest {
        val repo = repository()
        repo.joined()

        socket.receive(msgJson("m1"))
        socket.receive(msgJson("m1")) // duplicate, e.g. also delivered by a sync
        socket.receive(msgJson("m2", sentAt = 3_000))

        assertEquals(2, repo.observeMessages("hiking", Int.MAX_VALUE).first().size)
        assertEquals(2, repo.observeTotalUnread().first())
        assertEquals("hello m2", repo.observeRooms().first().single().lastMessagePreview)

        repo.markRead("hiking")
        assertEquals(0, repo.observeTotalUnread().first())
    }

    @Test
    fun `messages for rooms not joined are dropped`() = runTest {
        val repo = repository()
        socket.receive(msgJson("m1", roomId = "elsewhere"))
        assertNull(dao.getMessage("m1"))
    }

    @Test
    fun `rooms are ordered by latest activity`() = runTest {
        val repo = repository()
        repo.joined("books")
        now = 1_500
        repo.joined("hiking")
        assertEquals(listOf("hiking", "books"), repo.observeRooms().first().map { it.roomId })

        socket.receive(msgJson("m1", roomId = "books", sentAt = 9_000))
        assertEquals(listOf("books", "hiking"), repo.observeRooms().first().map { it.roomId })
    }

    @Test
    fun `creating a room whose name is taken returns the existing room`() = runTest {
        socket.reply = { frame ->
            (frame as? ClientFrame.Create)?.let {
                """{"type":"create_result","reqId":"${it.reqId}","created":false,"room":{"roomId":"hiking","roomName":"Hiking"}}"""
            }
        }
        val repo = repository()

        val result = repo.createRoom("  HIKING ")

        assertEquals(Result.Error(ChatError.NameTaken(RoomSummary("hiking", "Hiking"))), result)
        assertTrue(repo.observeRooms().first().isEmpty())
    }

    @Test
    fun `creating a new room joins it`() = runTest {
        socket.reply = { frame ->
            (frame as? ClientFrame.Create)?.let {
                """{"type":"create_result","reqId":"${it.reqId}","created":true,"room":{"roomId":"${it.roomId}","roomName":"${it.roomName}"}}"""
            }
        }
        val repo = repository()

        val result = repo.createRoom("Hiking  Club")

        assertEquals(Result.Success(RoomSummary("hiking club", "Hiking Club")), result)
        assertEquals("Hiking Club", repo.observeRooms().first().single().roomName)
    }

    @Test
    fun `search times out when the server does not answer`() = runTest {
        val repo = repository()
        val result = repo.searchRooms("hik") // the 5s wait runs on virtual time
        assertEquals(Result.Error(ChatError.Timeout), result)
    }

    @Test
    fun `search merges joined rooms with the server's results`() = runTest {
        socket.reply = { frame ->
            (frame as? ClientFrame.Search)?.let {
                """{"type":"search_result","reqId":"${it.reqId}","rooms":[{"roomId":"hiking","roomName":"Hiking"},{"roomId":"hike club","roomName":"Hike Club"}]}"""
            }
        }
        val repo = repository()
        repo.joined("hiking")

        val result = repo.searchRooms("hik") as Result.Success
        assertEquals(listOf("hiking", "hike club"), result.data.map { it.roomId })
    }

    @Test
    fun `on connect it says hello with its rooms and syncs by time when no message has a seq`() = runTest {
        val repo = repository()
        repo.joined()
        socket.receive(msgJson("m1", sentAt = 4_000))
        socket.sent.clear()

        repo.onConnected()

        val frames = socket.sentFrames()
        val hello = frames[0] as ClientFrame.Hello
        assertEquals(listOf("hiking"), hello.rooms.map { it.roomId })
        assertEquals("Sam", hello.name)
        assertEquals(deviceIds.deviceId(), hello.deviceId)
        // With the server, push tokens go over REST (DeviceRegistrar), not on the socket.
        assertEquals(2, frames.size)
        assertEquals(SyncCursor("hiking", since = 4_000L), (frames[1] as ClientFrame.Sync).rooms.single())
    }

    @Test
    fun `without the server, on connect it says hello with the local identity and registers the push token`() = runTest {
        val graph = ProfileGraph(mode = AppMode.LOCAL)
        graph.local.setDisplayName("Robin")
        val repo = repository(graph.profiles)
        socket.sent.clear()

        repo.onConnected(PushToken(PushType.FCM, "fcm-token"))

        val frames = socket.sentFrames()
        val hello = frames[0] as ClientFrame.Hello
        assertEquals(graph.local.profile.first().userId, hello.userId)
        assertEquals("Robin", hello.name)
        assertEquals(ClientFrame.RegisterPush(provider = "fcm", token = "fcm-token"), frames[1])
    }

    @Test
    fun `on connect it syncs after the highest seq`() = runTest {
        val repo = repository()
        repo.joined()
        socket.receive(msgJson("m1", seq = 7))
        socket.receive(msgJson("m2", seq = 9))
        socket.sent.clear()

        repo.onConnected()

        assertEquals(SyncCursor("hiking", sinceSeq = 9L), (socket.sentFrames()[1] as ClientFrame.Sync).rooms.single())
    }

    @Test
    fun `messages are ordered by seq, with ones still sending newest`() = runTest {
        val repo = repository()
        repo.joined()
        // Arrives out of order, and with server times that disagree with the seq.
        socket.receive(msgJson("b", seq = 2, sentAt = 1_000))
        socket.receive(msgJson("a", seq = 1, sentAt = 5_000))
        repo.sendMessage("hiking", "pending")

        val texts = repo.observeMessages("hiking", Int.MAX_VALUE).first().map { it.text }
        assertEquals(listOf("pending", "hello b", "hello a"), texts)
    }

    @Test
    fun `an ack stores the seq the server gave the message`() = runTest {
        val repo = repository()
        repo.joined()
        repo.sendMessage("hiking", "hi")
        val id = (socket.sentFrames().last() as ClientFrame.Send).id

        socket.receive("""{"type":"ack","id":"$id","sentAt":3000,"seq":12}""")

        assertEquals(12L, dao.getMessage(id)?.seq)
    }

    @Test
    fun `a rate-limited send is marked failed at once`() = runTest {
        val repo = repository()
        repo.joined()
        repo.sendMessage("hiking", "hi")
        val id = (socket.sentFrames().last() as ClientFrame.Send).id

        socket.receive("""{"type":"error","id":"$id","code":"rate_limited","retryAfterMs":4000}""")

        assertEquals(MessageStatus.FAILED, dao.getMessage(id)?.status)
    }

    @Test
    fun `deleting a room removes its messages and leaves it`() = runTest {
        val repo = repository()
        repo.joined()
        socket.receive(msgJson("m1"))

        repo.deleteRoom("hiking")

        assertTrue(repo.observeRooms().first().isEmpty())
        assertNull(dao.getMessage("m1"))
        assertEquals("hiking", (socket.sentFrames().last() as ClientFrame.Leave).roomId)
    }

    @Test
    fun `a join succeeds once the server confirms it, then catches up on the room`() = runTest {
        val repo = repository()

        assertEquals(Result.Success(Unit), repo.joined())

        assertNull(repo.observeRooms().first().single().pending)
        val frames = socket.sentFrames()
        assertTrue((frames[0] as ClientFrame.Join).reqId != null)
        assertEquals(ClientFrame.Sync(listOf(SyncCursor("hiking", since = 0))), frames[1])
    }

    @Test
    fun `with a server older than v4 (no welcome), joins and leaves count once sent, without a reqId`() = runTest {
        socket.serverVersion = 3
        val repo = repository(welcomed = false)
        repo.onConnected() // waits WELCOME_TIMEOUT_MS on virtual time, then settles on v3

        assertEquals(Result.Success(Unit), repo.joined())
        assertEquals(ClientFrame.Join("hiking", "Hiking"), socket.sentFrames().last { it is ClientFrame.Join })
        assertNull(repo.observeRooms().first().single().pending)

        assertEquals(Result.Success(Unit), repo.deleteRoom("hiking"))
        assertEquals(ClientFrame.Leave("hiking"), socket.sentFrames().last())
        assertTrue(repo.observeRooms().first().isEmpty())
    }

    @Test
    fun `a join right after connecting waits for the welcome before choosing how to send`() = runTest {
        val repo = repository(welcomed = false)
        val join = backgroundScope.async(UnconfinedTestDispatcher(testScheduler)) { repo.joined() }
        assertTrue(socket.sentFrames().none { it is ClientFrame.Join })

        socket.receive("""{"type":"welcome","v":4}""")

        assertEquals(Result.Success(Unit), join.await())
        assertTrue((socket.sentFrames().single { it is ClientFrame.Join } as ClientFrame.Join).reqId != null)
    }

    @Test
    fun `on reconnect, pending joins and leaves are retried`() = runTest {
        val repo = repository()
        repo.joined("books")
        socket.state.value = ConnectionState.DISCONNECTED
        repo.joined("hiking")
        repo.deleteRoom("books")
        assertEquals(
            mapOf("hiking" to RoomPending.JOIN, "books" to RoomPending.LEAVE),
            repo.observeRooms().first().associate { it.roomId to it.pending },
        )

        socket.state.value = ConnectionState.CONNECTED
        repo.onConnected()

        assertNull(repo.observeRooms().first().single().pending)
        assertEquals("hiking", repo.observeRooms().first().single().roomId)
        assertTrue(repo.updatingRooms.value.isEmpty())
    }

    @Test
    fun `a room is updating while its join is on its way`() = runTest {
        socket.answerMemberships = false
        val repo = repository()
        val join = backgroundScope.async(UnconfinedTestDispatcher(testScheduler)) { repo.joined() }

        assertEquals(setOf("hiking"), repo.updatingRooms.value)
        advanceTimeBy(ChatRemoteDataSource.REQUEST_TIMEOUT_MS + 1)

        assertEquals(Result.Error(ChatError.Timeout), join.await())
        assertTrue(repo.updatingRooms.value.isEmpty())
    }

    @Test
    fun `a retry while another join of the room is on its way waits for it and sends nothing more`() = runTest {
        socket.answerMemberships = false
        val repo = repository()
        val first = backgroundScope.async(UnconfinedTestDispatcher(testScheduler)) { repo.joined() }
        val second = backgroundScope.async(UnconfinedTestDispatcher(testScheduler)) { repo.joined() }
        val join = socket.sentFrames().single { it is ClientFrame.Join } as ClientFrame.Join

        socket.receive("""{"type":"join_result","reqId":"${join.reqId}","room":{"roomId":"hiking","roomName":"Hiking"}}""")

        assertEquals(Result.Success(Unit), first.await())
        assertEquals(Result.Success(Unit), second.await())
        assertEquals(1, socket.sentFrames().count { it is ClientFrame.Join })
    }

    @Test
    fun `a join the server doesn't answer stays pending, isn't in the hello, can't send, and can be retried`() = runTest {
        socket.answerMemberships = false
        val repo = repository()

        assertEquals(Result.Error(ChatError.Timeout), repo.joined()) // the 5s wait runs on virtual time

        assertEquals(RoomPending.JOIN, repo.observeRooms().first().single().pending)
        assertEquals(Result.Error(ChatError.NotJoined), repo.sendMessage("hiking", "hi"))
        repo.onConnected()
        assertEquals(emptyList<Any>(), (socket.sentFrames().last { it is ClientFrame.Hello } as ClientFrame.Hello).rooms)

        socket.answerMemberships = true
        assertEquals(Result.Success(Unit), repo.joined())
        assertNull(repo.observeRooms().first().single().pending)
    }

    @Test
    fun `joining offline keeps the room pending`() = runTest {
        socket.state.value = ConnectionState.DISCONNECTED
        val repo = repository()

        assertEquals(Result.Error(ChatError.NotConnected), repo.joined())
        assertEquals(RoomPending.JOIN, repo.observeRooms().first().single().pending)
    }

    @Test
    fun `a join the server refuses fails with its reason and stays pending`() = runTest {
        socket.reply = { frame ->
            (frame as? ClientFrame.Join)?.let { """{"type":"error","code":"internal","reqId":"${it.reqId}"}""" }
        }
        val repo = repository()

        assertEquals(Result.Error(ChatError.Rejected("internal")), repo.joined())
        assertEquals(RoomPending.JOIN, repo.observeRooms().first().single().pending)
    }

    @Test
    fun `a leave the server doesn't answer keeps the room, still a member in the hello, without notifications`() = runTest {
        val repo = repository()
        repo.joined()
        socket.answerMemberships = false

        assertEquals(Result.Error(ChatError.Timeout), repo.deleteRoom("hiking"))

        assertEquals(RoomPending.LEAVE, repo.observeRooms().first().single().pending)
        repo.onConnected()
        val hello = socket.sentFrames().last { it is ClientFrame.Hello } as ClientFrame.Hello
        assertEquals(listOf("hiking"), hello.rooms.map { it.roomId })
        // Still a member on the server, so messages come; they're kept but not notified.
        val payload = ChatPushPayload("m1", "hiking", "Hiking", "alex", "Alex", "hi", 2_000)
        assertNull(repo.onPushMessage(payload))
        assertEquals("hi", dao.getMessage("m1")?.text)

        socket.answerMemberships = true
        assertEquals(Result.Success(Unit), repo.deleteRoom("hiking"))
        assertTrue(repo.observeRooms().first().isEmpty())
    }

    @Test
    fun `joining a room whose leave is pending keeps it`() = runTest {
        val repo = repository()
        repo.joined()
        socket.answerMemberships = false
        repo.deleteRoom("hiking")
        socket.answerMemberships = true

        assertEquals(Result.Success(Unit), repo.joined())

        assertNull(repo.observeRooms().first().single().pending)
    }

    @Test
    fun `deleting a room whose join is pending removes it without asking the server`() = runTest {
        socket.answerMemberships = false
        val repo = repository()
        repo.joined()
        val sentBefore = socket.sent.size

        assertEquals(Result.Success(Unit), repo.deleteRoom("hiking"))

        assertTrue(repo.observeRooms().first().isEmpty())
        assertEquals(sentBefore, socket.sent.size)
    }

    @Test
    fun `a join or leave left pending queues the background retry, one that went through does not`() = runTest {
        val repo = repository()
        repo.joined("books")
        assertEquals(0, scheduler.scheduled)

        socket.state.value = ConnectionState.DISCONNECTED
        repo.joined("hiking")
        assertEquals(1, scheduler.scheduled)
        repo.deleteRoom("books")
        assertEquals(2, scheduler.scheduled)
        // A pending join deleted locally leaves nothing to retry.
        repo.deleteRoom("hiking")
        assertEquals(2, scheduler.scheduled)
    }

    @Test
    fun `on app start, the background retry is queued only if a room is pending`() = runTest {
        val repo = repository()
        repo.joined()
        repo.schedulePendingInBackground()
        assertEquals(0, scheduler.scheduled)

        socket.state.value = ConnectionState.DISCONNECTED
        repo.deleteRoom("hiking")
        repo.schedulePendingInBackground()
        assertEquals(2, scheduler.scheduled) // the failed leave, then app start
    }

    @Test
    fun `in the background, a pending join is finished over REST`() = runTest {
        socket.state.value = ConnectionState.DISCONNECTED
        val repo = repository()
        repo.joined()

        assertEquals(listOf(RoomSummary("hiking", "Hiking")), repo.pendingRooms())
        assertEquals(BackgroundRoomOutcome.DONE, repo.finishPendingInBackground("hiking"))

        assertEquals(listOf("join hiking Hiking"), membership.calls)
        assertNull(repo.observeRooms().first().single().pending)
        assertTrue(repo.pendingRooms().isEmpty())
        // Now a confirmed membership: the next hello carries it.
        socket.state.value = ConnectionState.CONNECTED
        repo.onConnected()
        assertEquals(listOf("hiking"), (socket.sentFrames().first { it is ClientFrame.Hello } as ClientFrame.Hello).rooms.map { it.roomId })
    }

    @Test
    fun `in the background, a pending leave is finished over REST and the room removed`() = runTest {
        val repo = repository()
        repo.joined()
        socket.state.value = ConnectionState.DISCONNECTED
        repo.deleteRoom("hiking")

        assertEquals(BackgroundRoomOutcome.DONE, repo.finishPendingInBackground("hiking"))

        assertEquals(listOf("leave hiking"), membership.calls)
        assertTrue(repo.observeRooms().first().isEmpty())
    }

    @Test
    fun `a background attempt that doesn't go through keeps the room pending`() = runTest {
        val repo = repository()
        repo.joined()
        socket.state.value = ConnectionState.DISCONNECTED
        repo.deleteRoom("hiking")

        for (outcome in listOf(BackgroundRoomOutcome.RETRY_LATER, BackgroundRoomOutcome.UNAUTHORIZED, BackgroundRoomOutcome.REFUSED)) {
            membership.outcome = outcome
            assertEquals(outcome, repo.finishPendingInBackground("hiking"))
            assertEquals(RoomPending.LEAVE, repo.observeRooms().first().single().pending)
        }
    }

    @Test
    fun `a room settled meanwhile is not sent in the background`() = runTest {
        val repo = repository()
        repo.joined()

        assertEquals(BackgroundRoomOutcome.DONE, repo.finishPendingInBackground("hiking")) // not pending
        assertEquals(BackgroundRoomOutcome.DONE, repo.finishPendingInBackground("gone")) // not stored
        assertTrue(membership.calls.isEmpty())
    }

    @Test
    fun `a hello waits for a background leave in flight, so it can't add the room back`() = runTest {
        val repo = repository()
        repo.joined()
        socket.state.value = ConnectionState.DISCONNECTED
        repo.deleteRoom("hiking")
        membership.gate = CompletableDeferred()
        val leave = backgroundScope.async(UnconfinedTestDispatcher(testScheduler)) { repo.finishPendingInBackground("hiking") }

        socket.state.value = ConnectionState.CONNECTED
        val connected = backgroundScope.async(UnconfinedTestDispatcher(testScheduler)) { repo.onConnected() }
        assertTrue(socket.sentFrames().none { it is ClientFrame.Hello })

        membership.gate!!.complete(Unit)
        assertEquals(BackgroundRoomOutcome.DONE, leave.await())
        connected.await()
        val hello = socket.sentFrames().single { it is ClientFrame.Hello } as ClientFrame.Hello
        assertTrue(hello.rooms.isEmpty())
    }

    @Test
    fun `a background join that finishes while connected tells the connection and catches up`() = runTest {
        socket.state.value = ConnectionState.DISCONNECTED
        val repo = repository()
        repo.joined()
        socket.state.value = ConnectionState.CONNECTED

        repo.finishPendingInBackground("hiking")

        val frames = socket.sentFrames()
        assertEquals(ClientFrame.Join(roomId = "hiking", roomName = "Hiking"), frames.single { it is ClientFrame.Join })
        assertEquals(listOf("hiking"), (frames.last() as ClientFrame.Sync).rooms.map { it.roomId })
    }

    @Test
    fun `a push for a room being left queues the background retry`() = runTest {
        val repo = repository()
        repo.joined()
        socket.state.value = ConnectionState.DISCONNECTED
        repo.deleteRoom("hiking")
        val before = scheduler.scheduled

        assertNull(repo.onPushMessage(ChatPushPayload("m1", "hiking", "Hiking", "alex", "Alex", "hi", 2_000)))

        assertEquals(before + 1, scheduler.scheduled)
    }

    @Test
    fun `a send the server couldn't store is marked failed at once`() = runTest {
        val repo = repository()
        repo.joined()
        repo.sendMessage("hiking", "hi")
        val id = (socket.sentFrames().last() as ClientFrame.Send).id

        socket.receive("""{"type":"error","id":"$id","code":"internal"}""")

        assertEquals(MessageStatus.FAILED, dao.getMessage(id)?.status)
    }

    @Test
    fun `a pushed message is stored once and returned only the first time`() = runTest {
        val repo = repository()
        repo.joined()
        val payload = ChatPushPayload("m1", "hiking", "Hiking", "alex", "Alex", "hi", 2_000)

        assertEquals("m1", repo.onPushMessage(payload)?.id)
        assertNull(repo.onPushMessage(payload))
        assertEquals(1, repo.observeTotalUnread().first())
    }

    private suspend fun syncCursor(repo: ChatRepositoryImpl): SyncCursor {
        socket.sent.clear()
        repo.onConnected()
        return socket.sentFrames().filterIsInstance<ClientFrame.Sync>().single().rooms.single()
    }

    @Test
    fun `a pushed message does not move the sync cursor past messages still missing`() = runTest {
        val repo = repository()
        repo.joined()
        repo.onConnected()
        socket.receive(msgJson("m5", seq = 5))
        socket.receive("""{"type":"sync_done","roomId":"hiking","upToSeq":5}""")
        socket.state.value = ConnectionState.DISCONNECTED

        // While the app has no connection, a push for seq 10 arrives; 6 to 9 never came.
        repo.onPushMessage(ChatPushPayload("m10", "hiking", "Hiking", "alex", "Alex", "hi", 2_000, seq = 10))
        socket.state.value = ConnectionState.CONNECTED

        assertEquals(SyncCursor("hiking", sinceSeq = 5L), syncCursor(repo))
    }

    @Test
    fun `sync_done moves the cursor even without messages, and live messages move it once synced`() = runTest {
        val repo = repository()
        repo.joined()
        repo.onConnected()
        // Before the room's sync is done, a live message doesn't count: earlier ones may still be on their way.
        socket.receive(msgJson("m3", seq = 3))
        assertEquals(null, dao.getRoom("hiking")?.syncedSeq)

        socket.receive("""{"type":"sync_done","roomId":"hiking","upToSeq":4}""") // seq 4 was skipped
        assertEquals(4L, dao.getRoom("hiking")?.syncedSeq)
        socket.receive(msgJson("m6", seq = 6))
        assertEquals(SyncCursor("hiking", sinceSeq = 6L), syncCursor(repo))
    }

    @Test
    fun `a truncated sync leaves a gap that loading older messages fills`() = runTest {
        socket.reply = { frame ->
            (frame as? ClientFrame.History)?.let {
                val (messages, hasMore) = when (it.beforeSeq) {
                    151L -> (101..150) to true
                    else -> (51..100) to true
                }
                val json = messages.joinToString(",") { seq -> msgJson("m$seq", seq = seq.toLong(), sentAt = seq.toLong()) }
                """{"type":"history_result","reqId":"${it.reqId}","roomId":"hiking","messages":[$json],"hasMore":$hasMore}"""
            }
        }
        val repo = repository()
        repo.joined()
        repo.onConnected()
        socket.receive(msgJson("m50", seq = 50))
        socket.receive("""{"type":"sync_done","roomId":"hiking","upToSeq":50}""")
        socket.state.value = ConnectionState.DISCONNECTED
        socket.state.value = ConnectionState.CONNECTED
        repo.onConnected()
        // Came back after 300 messages: the newest 150 (151..300) and a gap from 51 to 150.
        socket.receive("""{"type":"sync_done","roomId":"hiking","upToSeq":300,"truncated":true,"oldestSeq":151}""")
        assertEquals(50L to 151L, dao.getRoom("hiking")!!.let { it.gapAfterSeq to it.gapBeforeSeq })
        // The cached m50 is below the gap: hidden, so the list ends at the gap instead of jumping over it.
        assertEquals(emptyList<String>(), repo.observeMessages("hiking", Int.MAX_VALUE).first().map { it.id })

        assertEquals(Result.Success(true), repo.loadOlder("hiking"))
        assertEquals(101L, dao.getRoom("hiking")?.gapBeforeSeq)
        assertEquals(ChatRepository.PAGE_SIZE, socket.sentFrames().filterIsInstance<ClientFrame.History>().last().limit)
        assertEquals(50, repo.observeMessages("hiking", Int.MAX_VALUE).first().size) // 101..150
        // A window shows only the newest of them.
        assertEquals(listOf("m150", "m149"), repo.observeMessages("hiking", 2).first().map { it.id })

        assertEquals(Result.Success(false), repo.loadOlder("hiking")) // reached seq 51: right after the gap's start
        assertEquals(null, dao.getRoom("hiking")?.gapBeforeSeq)
        assertTrue(dao.hasSeq("hiking", 51) && dao.hasSeq("hiking", 150))
        assertEquals("m50", repo.observeMessages("hiking", Int.MAX_VALUE).first().last().id) // gap closed: the cache shows again
        assertEquals(300L, dao.getRoom("hiking")?.syncedSeq)
        assertEquals(Result.Success(false), repo.loadOlder("hiking")) // nothing left: no request
        assertEquals(2, socket.sentFrames().count { it is ClientFrame.History })
    }

    @Test
    fun `room hints in a burst become one sync, resuming before the lowest`() = runTest {
        val repo = repository()
        repo.joined()
        repo.onConnected()
        socket.receive("""{"type":"sync_done","roomId":"hiking","upToSeq":10}""")
        socket.sent.clear()

        socket.receive("""{"type":"room_hint","roomId":"hiking","seq":12}""")
        socket.receive("""{"type":"room_hint","roomId":"hiking","seq":11}""")
        socket.receive("""{"type":"room_hint","roomId":"hiking","seq":13}""")
        assertTrue(socket.sentFrames().isEmpty())

        advanceTimeBy(ChatRepositoryImpl.HINT_DEBOUNCE_MS + 1)
        val syncs = socket.sentFrames().filterIsInstance<ClientFrame.Sync>()
        assertEquals(listOf(SyncCursor("hiking", sinceSeq = 10L)), syncs.single().rooms)
    }

    @Test
    fun `a hint below the watermark syncs only when that message is missing`() = runTest {
        val repo = repository()
        repo.joined()
        repo.onConnected()
        socket.receive("""{"type":"sync_done","roomId":"hiking","upToSeq":10}""")
        socket.receive(msgJson("m9", seq = 9))
        socket.sent.clear()

        socket.receive("""{"type":"room_hint","roomId":"hiking","seq":9}""") // have it
        advanceTimeBy(ChatRepositoryImpl.HINT_DEBOUNCE_MS + 1)
        assertTrue(socket.sentFrames().isEmpty())

        socket.receive("""{"type":"room_hint","roomId":"hiking","seq":8}""") // stored late, after 10
        advanceTimeBy(ChatRepositoryImpl.HINT_DEBOUNCE_MS + 1)
        assertEquals(SyncCursor("hiking", sinceSeq = 7L), (socket.sentFrames().single() as ClientFrame.Sync).rooms.single())
    }

    @Test
    fun `a resync syncs from before the first missing seq, even when live messages moved the watermark past it`() = runTest {
        val repo = repository()
        repo.joined()
        repo.onConnected()
        socket.receive("""{"type":"sync_done","roomId":"hiking","upToSeq":10}""")
        // 11 was lost between server instances; 12 arrived live and moved the watermark past it.
        socket.receive(msgJson("m12", seq = 12))
        assertEquals(12L, dao.getRoom("hiking")?.syncedSeq)
        socket.sent.clear()

        socket.receive("""{"type":"resync","rooms":[{"roomId":"hiking","fromSeq":11},{"roomId":"unknown","fromSeq":1}]}""")

        assertEquals(10L, dao.getRoom("hiking")?.syncedSeq)
        assertEquals(listOf(SyncCursor("hiking", sinceSeq = 10L)), (socket.sentFrames().single() as ClientFrame.Sync).rooms)
    }

    @Test
    fun `after a resync, live messages don't move the watermark until the room's sync is done`() = runTest {
        val repo = repository()
        repo.joined()
        repo.onConnected()
        socket.receive("""{"type":"sync_done","roomId":"hiking","upToSeq":10}""")
        socket.receive("""{"type":"resync","rooms":[{"roomId":"hiking","fromSeq":8}]}""")
        assertEquals(7L, dao.getRoom("hiking")?.syncedSeq)

        socket.receive(msgJson("m13", seq = 13)) // arrives before the sync's answer
        assertEquals(7L, dao.getRoom("hiking")?.syncedSeq)

        socket.receive("""{"type":"sync_done","roomId":"hiking","upToSeq":13}""")
        assertEquals(13L, dao.getRoom("hiking")?.syncedSeq)
        socket.receive(msgJson("m14", seq = 14))
        assertEquals(14L, dao.getRoom("hiking")?.syncedSeq)
    }

    @Test
    fun `the focused room is sent now and again on every connection`() = runTest {
        val repo = repository()
        repo.joined()
        repo.focusRoom("hiking", visible = true)
        assertEquals(ClientFrame.Focus("hiking"), socket.sentFrames().last())

        socket.sent.clear()
        repo.onConnected()
        assertTrue(ClientFrame.Focus("hiking") in socket.sentFrames())

        // Another room's screen took over before this one's hid: the late "hidden" doesn't clear it.
        repo.focusRoom("books", visible = true)
        repo.focusRoom("hiking", visible = false)
        repo.focusRoom("books", visible = false)
        assertEquals(
            listOf(ClientFrame.Focus("books"), ClientFrame.Focus(null)),
            socket.sentFrames().filterIsInstance<ClientFrame.Focus>().takeLast(2),
        )
    }

    @Test
    fun `messages still sending from a previous run are failed on start`() = runTest {
        val repo = repository()
        repo.joined()
        socket.state.value = ConnectionState.CONNECTED
        repo.sendMessage("hiking", "hi")
        val id = socket.sentFrames().filterIsInstance<ClientFrame.Send>().single().id

        // A new process: the previous one's ack timeout never ran.
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { repo.processIncoming() }

        assertEquals(MessageStatus.FAILED, dao.getMessage(id)?.status)
    }

    // Deleted accounts: their messages keep the name and get the "Deleted user" label.

    @Test
    fun `user_deleted labels every stored message of that sender, and only those`() = runTest {
        val repo = repository()
        repo.joined("hiking")
        repo.joined("books")
        socket.receive(msgJson("m1", sender = "alex", seq = 1))
        socket.receive(msgJson("m2", roomId = "books", sender = "alex", seq = 1))
        socket.receive(msgJson("m3", sender = "sam", seq = 2))

        socket.receive("""{"type":"user_deleted","userId":"alex"}""")

        assertEquals(true, dao.getMessage("m1")?.senderDeleted)
        assertEquals(true, dao.getMessage("m2")?.senderDeleted)
        assertEquals(false, dao.getMessage("m3")?.senderDeleted)
        // The name stays.
        assertEquals("Alex", repo.observeMessages("hiking", 10).first().first { it.id == "m1" }.senderName)
        assertEquals(true, repo.observeMessages("hiking", 10).first().first { it.id == "m1" }.senderDeleted)
    }

    @Test
    fun `a sync's deletedSenders labels the copies this device already had`() = runTest {
        val repo = repository()
        repo.joined("hiking")
        socket.receive(msgJson("m1", sender = "alex", seq = 1))

        socket.receive("""{"type":"sync_done","roomId":"hiking","upToSeq":1,"deletedSenders":["alex"]}""")

        assertEquals(true, dao.getMessage("m1")?.senderDeleted)
    }

    @Test
    fun `a message that arrives flagged senderDeleted is stored with the label, also over an existing copy`() = runTest {
        val repo = repository()
        repo.joined("hiking")
        socket.receive(msgJson("m1", sender = "alex", seq = 1))
        val flagged = msgJson("m1", sender = "alex", seq = 1).dropLast(1) + ""","senderDeleted":true}"""
        val fresh = msgJson("m2", sender = "alex", seq = 2).dropLast(1) + ""","senderDeleted":true}"""

        socket.receive(flagged)
        socket.receive(fresh)

        assertEquals(true, dao.getMessage("m1")?.senderDeleted)
        assertEquals(true, dao.getMessage("m2")?.senderDeleted)
    }

    // Room limits

    @Test
    fun `creating a room over the hourly limit says so`() = runTest {
        socket.reply = { frame ->
            (frame as? ClientFrame.Create)?.let {
                """{"type":"error","reqId":"${it.reqId}","code":"rate_limited","retryAfterMs":60000}"""
            }
        }
        val repo = repository()

        assertEquals(Result.Error(ChatError.TooManyNewRooms(60_000)), repo.createRoom("Brand new"))
        assertTrue(repo.observeRooms().first().isEmpty())
    }

    @Test
    fun `a join over the membership cap says so and stays pending, for a retry`() = runTest {
        socket.reply = { frame ->
            (frame as? ClientFrame.Join)?.reqId?.let { """{"type":"error","reqId":"$it","code":"too_many_rooms"}""" }
        }
        val repo = repository()

        assertEquals(Result.Error(ChatError.TooManyRooms), repo.joined("hiking"))
        assertEquals(RoomPending.JOIN, dao.getRoom("hiking")?.pending)
    }
}
