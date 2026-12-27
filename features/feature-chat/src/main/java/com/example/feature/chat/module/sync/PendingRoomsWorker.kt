package com.example.feature.chat.module.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.auth.mode.AppMode
import com.example.auth.mode.AppModeProvider
import com.example.auth.model.SessionState
import com.example.auth.session.SessionStateProvider
import com.example.feature.chat.model.domain.BackgroundRoomOutcome
import com.example.feature.chat.module.domain.ChatRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first

/**
 * Finishes the joins and leaves still pending over REST, so they take effect while the app is in the background (a
 * leave, for one, stops the server's pushes for that room). Runs once there is a network, at most [MAX_ATTEMPTS]
 * times with backoff; after that the rooms stay pending, for the next connection or the user's Retry.
 *
 * Only with the server and someone signed in: the calls act for the account. A join or leave the app is sending at
 * the same moment (the user's Retry, a reconnect) is not sent twice: the repository does one per room at a time.
 */
@HiltWorker
class PendingRoomsWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repository: ChatRepository,
    private val sessions: SessionStateProvider,
    private val modes: AppModeProvider,
) : CoroutineWorker(context, params) {
    companion object {
        /** Attempts in all, the first included. */
        const val MAX_ATTEMPTS = 5
    }

    override suspend fun doWork(): Result {
        if (modes.mode.first() != AppMode.SERVER) return Result.success()
        // Checked before any call: signed out, there is nothing to do (sign out also clears the rooms).
        if (!isSignedIn()) return Result.success()

        var retryLater = false
        val tried = mutableSetOf<String>()
        // Again until no new ones: a room can become pending while this runs, and the job isn't queued twice.
        while (true) {
            val rooms = repository.pendingRooms().filter { it.roomId !in tried }
            if (rooms.isEmpty()) break
            for (room in rooms) {
                // Again before each call: the session can end while this runs.
                if (!isSignedIn()) return Result.success()
                tried += room.roomId
                when (repository.finishPendingInBackground(room.roomId)) {
                    BackgroundRoomOutcome.DONE, BackgroundRoomOutcome.REFUSED -> Unit
                    BackgroundRoomOutcome.RETRY_LATER -> retryLater = true
                    // Signed out (a refused refresh ends the session): stop. Still signed in: the refresh itself
                    // failed, most likely offline, so later.
                    BackgroundRoomOutcome.UNAUTHORIZED -> if (isSignedIn()) retryLater =
                        true else return Result.success()
                    // Only the socket can finish these; the rooms stay as they are.
                    BackgroundRoomOutcome.UNSUPPORTED -> return Result.success()
                    // The server couldn't be verified: no more calls to it, and no retries (they'd fail the same).
                    BackgroundRoomOutcome.INSECURE -> return Result.failure()
                }
            }
        }
        return when {
            !retryLater -> Result.success()
            runAttemptCount + 1 >= MAX_ATTEMPTS -> Result.failure() // gave up; still pending, shown with Retry
            else -> Result.retry()
        }
    }

    private suspend fun isSignedIn() =
        sessions.state.first { it !is SessionState.Loading } is SessionState.SignedIn
}
