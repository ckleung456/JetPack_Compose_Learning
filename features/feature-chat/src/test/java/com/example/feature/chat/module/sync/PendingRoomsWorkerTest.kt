package com.example.feature.chat.module.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import com.example.auth.mode.AppMode
import com.example.auth.model.SessionState
import com.example.feature.chat.FakeAccount
import com.example.feature.chat.FakeAppMode
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.model.domain.BackgroundRoomOutcome
import com.example.feature.chat.model.domain.RoomPending
import com.example.feature.chat.room
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PendingRoomsWorkerTest {

    private val repository = FakeChatRepository()
    private val account = FakeAccount()
    private val modes = FakeAppMode(AppMode.SERVER)

    private suspend fun run(attempt: Int = 0): ListenableWorker.Result {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val worker = TestListenableWorkerBuilder<PendingRoomsWorker>(context)
            .setRunAttemptCount(attempt)
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) =
                    PendingRoomsWorker(appContext, workerParameters, repository, account, modes)
            })
            .build()
        return worker.doWork()
    }

    private fun pending(vararg rooms: Pair<String, RoomPending>) {
        repository.rooms.value = rooms.map { (id, p) -> room(id, pending = p) } + room("joined")
    }

    @Test
    fun `finishes every pending join and leave, then is done`() = runTest {
        pending("hiking" to RoomPending.JOIN, "books" to RoomPending.LEAVE)

        assertEquals(ListenableWorker.Result.success(), run())

        assertEquals(listOf("hiking", "books"), repository.finishedInBackground)
        assertEquals(listOf("hiking", "joined"), repository.rooms.value.map { it.roomId })
        assertTrue(repository.rooms.value.all { it.pending == null })
    }

    @Test
    fun `makes no call when nobody is signed in`() = runTest {
        pending("hiking" to RoomPending.JOIN)
        account.state.value = SessionState.SignedOut

        assertEquals(ListenableWorker.Result.success(), run())

        assertTrue(repository.finishedInBackground.isEmpty())
    }

    @Test
    fun `makes no call without the server`() = runTest {
        pending("hiking" to RoomPending.JOIN)
        modes.state.value = AppMode.LOCAL

        assertEquals(ListenableWorker.Result.success(), run())

        assertTrue(repository.finishedInBackground.isEmpty())
    }

    @Test
    fun `stops before the next call when the session ends during the run`() = runTest {
        pending("hiking" to RoomPending.JOIN, "books" to RoomPending.LEAVE)
        repository.onBackgroundAttempt = { account.state.value = SessionState.SignedOut }

        assertEquals(ListenableWorker.Result.success(), run())

        assertEquals(listOf("hiking"), repository.finishedInBackground)
    }

    @Test
    fun `tries again later while the server can't be reached, up to five attempts in all`() = runTest {
        pending("hiking" to RoomPending.JOIN)
        repository.backgroundOutcome = { BackgroundRoomOutcome.RETRY_LATER }

        for (attempt in 0 until PendingRoomsWorker.MAX_ATTEMPTS - 1) {
            assertEquals(ListenableWorker.Result.retry(), run(attempt))
        }
        // The fifth attempt gives up; the room stays pending, for the next connection or Retry.
        assertEquals(ListenableWorker.Result.failure(), run(PendingRoomsWorker.MAX_ATTEMPTS - 1))
        assertEquals(PendingRoomsWorker.MAX_ATTEMPTS, repository.finishedInBackground.size)
        assertEquals(RoomPending.JOIN, repository.rooms.value.first().pending)
    }

    @Test
    fun `a refused token stops the job if it ended the session, else tries again later`() = runTest {
        pending("hiking" to RoomPending.JOIN)
        repository.backgroundOutcome = { BackgroundRoomOutcome.UNAUTHORIZED }
        assertEquals(ListenableWorker.Result.retry(), run())

        repository.onBackgroundAttempt = { account.state.value = SessionState.SignedOut }
        assertEquals(ListenableWorker.Result.success(), run())
    }

    @Test
    fun `stops when the server has no REST route, leaving the rest for the socket`() = runTest {
        pending("hiking" to RoomPending.JOIN, "books" to RoomPending.LEAVE)
        repository.backgroundOutcome = { BackgroundRoomOutcome.UNSUPPORTED }

        assertEquals(ListenableWorker.Result.success(), run())

        assertEquals(listOf("hiking"), repository.finishedInBackground)
    }

    @Test
    fun `a server that can't be verified gets no more calls, and the job doesn't retry`() = runTest {
        pending("hiking" to RoomPending.JOIN, "books" to RoomPending.LEAVE)
        repository.backgroundOutcome = { BackgroundRoomOutcome.INSECURE }

        assertEquals(ListenableWorker.Result.failure(), run())

        assertEquals(listOf("hiking"), repository.finishedInBackground)
        assertEquals(RoomPending.JOIN, repository.rooms.value.first { it.roomId == "hiking" }.pending)
    }

    @Test
    fun `a refused request is not retried by the job, and the others still go`() = runTest {
        pending("hiking" to RoomPending.JOIN, "books" to RoomPending.LEAVE)
        repository.backgroundOutcome = { id -> if (id == "hiking") BackgroundRoomOutcome.REFUSED else BackgroundRoomOutcome.DONE }

        assertEquals(ListenableWorker.Result.success(), run())

        assertEquals(listOf("hiking", "books"), repository.finishedInBackground)
        assertEquals(RoomPending.JOIN, repository.rooms.value.first { it.roomId == "hiking" }.pending)
    }

    @Test
    fun `also finishes a room that became pending while it ran, each room once`() = runTest {
        pending("hiking" to RoomPending.JOIN)
        repository.onBackgroundAttempt = { id ->
            if (id == "hiking") {
                repository.rooms.value += room("books", pending = RoomPending.LEAVE)
            }
        }
        repository.backgroundOutcome = { id -> if (id == "hiking") BackgroundRoomOutcome.RETRY_LATER else BackgroundRoomOutcome.DONE }

        assertEquals(ListenableWorker.Result.retry(), run())

        assertEquals(listOf("hiking", "books"), repository.finishedInBackground)
    }
}
