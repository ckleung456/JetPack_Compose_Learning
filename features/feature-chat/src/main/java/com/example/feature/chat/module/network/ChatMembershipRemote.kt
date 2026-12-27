package com.example.feature.chat.module.network

import com.example.auth.network.isInsecureConnection
import com.example.feature.chat.model.domain.BackgroundRoomOutcome
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.model.network.ChatMembershipApi
import com.example.feature.chat.model.network.JoinRoomBody
import retrofit2.Response
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Joins and leaves over REST, each answered with what a background retry should do next. */
interface ChatMembershipRemote {
    suspend fun join(room: RoomSummary): BackgroundRoomOutcome

    suspend fun leave(roomId: String): BackgroundRoomOutcome
}

@Singleton
class ChatMembershipRemoteImpl @Inject constructor(
    private val api: ChatMembershipApi,
) : ChatMembershipRemote {
    companion object {
        internal fun outcomeOf(status: Int): BackgroundRoomOutcome = when {
            status in 200..299 -> BackgroundRoomOutcome.DONE
            // The token couldn't be refreshed: the session ended, or the refresh itself failed (offline).
            status == 401 -> BackgroundRoomOutcome.UNAUTHORIZED
            // A server older than these routes: only the socket can finish it.
            status == 404 -> BackgroundRoomOutcome.UNSUPPORTED
            status == 408 || status == 429 || status >= 500 -> BackgroundRoomOutcome.RETRY_LATER
            else -> BackgroundRoomOutcome.REFUSED // e.g. 400: retrying the same request won't help
        }
    }

    override suspend fun join(room: RoomSummary) =
        call { api.join(room.roomId, JoinRoomBody(room.roomName)) }

    override suspend fun leave(roomId: String) = call { api.leave(roomId) }

    private suspend fun call(request: suspend () -> Response<*>): BackgroundRoomOutcome = try {
        outcomeOf(request().code())
    } catch (e: IOException) {
        if (e.isInsecureConnection()) BackgroundRoomOutcome.INSECURE else BackgroundRoomOutcome.RETRY_LATER
    }
}
