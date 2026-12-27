package com.example.feature.chat.module.network

import com.example.feature.chat.model.domain.BackgroundRoomOutcome
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.model.network.ChatMembershipApi
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

class ChatMembershipRemoteTest {

    private val server = MockWebServer().apply { start() }
    private val remote = ChatMembershipRemoteImpl(
        Retrofit.Builder()
            .baseUrl(server.url("/"))
            .client(OkHttpClient.Builder().callTimeout(2, TimeUnit.SECONDS).build())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(ChatMembershipApi::class.java)
    )

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun `joins with PUT and the room's name, its id escaped in the path`() = runTest {
        server.enqueue(MockResponse().setBody("""{"room":{"roomId":"book club","roomName":"Book Club"}}"""))

        assertEquals(BackgroundRoomOutcome.DONE, remote.join(RoomSummary("book club", "Book Club")))

        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/v1/rooms/book%20club/membership", request.path)
        assertEquals("""{"roomName":"Book Club"}""", request.body.readUtf8())
    }

    @Test
    fun `leaves with DELETE`() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))

        assertEquals(BackgroundRoomOutcome.DONE, remote.leave("hiking"))

        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/v1/rooms/hiking/membership", request.path)
    }

    @Test
    fun `answers what the background retry should do for each status`() {
        val expected = mapOf(
            200 to BackgroundRoomOutcome.DONE,
            204 to BackgroundRoomOutcome.DONE,
            401 to BackgroundRoomOutcome.UNAUTHORIZED,
            404 to BackgroundRoomOutcome.UNSUPPORTED,
            408 to BackgroundRoomOutcome.RETRY_LATER,
            429 to BackgroundRoomOutcome.RETRY_LATER,
            500 to BackgroundRoomOutcome.RETRY_LATER,
            503 to BackgroundRoomOutcome.RETRY_LATER,
            400 to BackgroundRoomOutcome.REFUSED,
            403 to BackgroundRoomOutcome.REFUSED,
        )
        for ((status, outcome) in expected) assertEquals("HTTP $status", outcome, ChatMembershipRemoteImpl.outcomeOf(status))
    }

    @Test
    fun `maps the server's error answers`() = runTest {
        for ((status, outcome) in listOf(
            401 to BackgroundRoomOutcome.UNAUTHORIZED,
            503 to BackgroundRoomOutcome.RETRY_LATER,
            400 to BackgroundRoomOutcome.REFUSED,
        )) {
            server.enqueue(MockResponse().setResponseCode(status).setBody("""{"error":{"code":"x","message":"x"}}"""))
            assertEquals("HTTP $status", outcome, remote.leave("hiking"))
        }
    }

    @Test
    fun `a server whose key isn't pinned is insecure, not retried later, and gets nothing`() = runTest {
        val tls = PinnedTlsServer()
        try {
            val pinned = ChatMembershipRemoteImpl(tls.api(pinned = false))

            assertEquals(BackgroundRoomOutcome.INSECURE, pinned.leave("hiking"))
            assertEquals(0, tls.server.requestCount)

            tls.server.enqueue(MockResponse().setResponseCode(204))
            assertEquals(BackgroundRoomOutcome.DONE, ChatMembershipRemoteImpl(tls.api(pinned = true)).leave("hiking"))
        } finally {
            tls.server.shutdown()
        }
    }

    @Test
    fun `no answer at all is tried again later`() = runTest {
        server.shutdown()

        assertEquals(BackgroundRoomOutcome.RETRY_LATER, remote.leave("hiking"))
        assertEquals(BackgroundRoomOutcome.RETRY_LATER, remote.join(RoomSummary("hiking", "Hiking")))
    }
}
