package com.example.auth.network

import com.example.auth.FakeAuthRemote
import com.example.auth.FakeSessionLocal
import com.example.auth.model.AuthError
import com.example.auth.model.SessionState
import com.example.auth.sessionManager
import com.example.auth.stored
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** The interceptor and authenticator together, against a real HTTP server. */
class TokenAuthenticatorTest {

    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val local = FakeSessionLocal(stored(1))
    private val remote = FakeAuthRemote()
    private val sessions = sessionManager(local, remote, scope)
    private val client = OkHttpClient.Builder()
        .addInterceptor(AuthHeaderInterceptor(sessions))
        .authenticator(TokenAuthenticator(sessions))
        .build()

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() {
        server.shutdown()
        scope.cancel()
    }

    private fun get() = client.newCall(Request.Builder().url(server.url("/v1/me")).build()).execute()

    @Test
    fun `adds the access token from memory`() {
        server.enqueue(MockResponse().setBody("{}"))

        get().use { assertEquals(200, it.code) }

        assertEquals("Bearer access-1", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun `on a 401 it refreshes once and retries with the new token`() {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setBody("{}"))

        get().use { assertEquals(200, it.code) }

        assertEquals("Bearer access-1", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer access-2", server.takeRequest().getHeader("Authorization"))
        assertEquals(listOf("refresh-1"), remote.refreshedWith)
    }

    @Test
    fun `gives up when the refresh fails, and the user is signed out`() {
        remote.refreshError = AuthError.SessionExpired
        server.enqueue(MockResponse().setResponseCode(401))

        get().use { assertEquals(401, it.code) }

        assertEquals(1, server.requestCount)
        assertEquals(SessionState.SignedOut, sessions.state.value)
        assertNull(runBlocking { local.read() })
    }

    @Test
    fun `retries only once when the new token is rejected too`() {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(401))

        get().use { assertEquals(401, it.code) }

        assertEquals(2, server.requestCount)
    }
}
