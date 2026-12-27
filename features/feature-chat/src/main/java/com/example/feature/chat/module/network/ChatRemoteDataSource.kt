package com.example.feature.chat.module.network

import com.example.domain.Result
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.ConnectionState
import com.example.feature.chat.model.network.ClientFrame
import com.example.feature.chat.model.network.ServerFrame
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds

/** Typed frames over the [ChatSocket], plus request/response matching by `reqId`. */
@Singleton
class ChatRemoteDataSource @Inject constructor(
    private val socket: ChatSocket,
    private val protocol: ChatProtocol,
) {
    companion object {
        const val REQUEST_TIMEOUT_MS = 5_000L
    }

    val connectionState: StateFlow<ConnectionState> get() = socket.state

    /** Every frame the server sends; frames this version doesn't know are skipped. */
    val frames: Flow<ServerFrame> = socket.incoming.mapNotNull(protocol::decode)

    fun send(frame: ClientFrame): Boolean = socket.send(protocol.encode(frame))

    /**
     * Sends the frame [build] makes for a fresh request id and waits for the reply [match] picks out, or a server
     * error carrying that id.
     */
    suspend fun <T : ServerFrame> request(
        timeoutMs: Long = REQUEST_TIMEOUT_MS,
        build: (reqId: String) -> ClientFrame,
        match: (reqId: String, frame: ServerFrame) -> T?,
    ): Result<T, ChatError> {
        if (socket.state.value != ConnectionState.CONNECTED) return Result.Error(ChatError.NotConnected)
        val reqId = UUID.randomUUID().toString()
        return coroutineScope {
            // Subscribe before sending: frames has no replay, so a fast reply would otherwise be missed.
            val reply = async(start = CoroutineStart.UNDISPATCHED) {
                frames.first {
                    match(
                        reqId,
                        it
                    ) != null || (it is ServerFrame.Error && it.reqId == reqId)
                }
            }
            if (!send(build(reqId))) {
                reply.cancel()
                return@coroutineScope Result.Error(ChatError.NotConnected)
            }
            val frame = withTimeoutOrNull(timeoutMs.milliseconds) { reply.await() }
            when (frame) {
                null -> {
                    reply.cancel()
                    Result.Error(ChatError.Timeout)
                }

                is ServerFrame.Error -> Result.Error(frame.toChatError())

                else -> Result.Success(match(reqId, frame)!!)
            }
        }
    }
}

/** A server's answer to a request, as a [ChatError]: the room limits by name, anything else as [ChatError.Rejected]. */
internal fun ServerFrame.Error.toChatError(): ChatError = when (code) {
    ServerFrame.Error.CODE_RATE_LIMITED -> ChatError.TooManyNewRooms(retryAfterMs)
    ServerFrame.Error.CODE_TOO_MANY_ROOMS -> ChatError.TooManyRooms
    else -> ChatError.Rejected(message ?: code)
}
