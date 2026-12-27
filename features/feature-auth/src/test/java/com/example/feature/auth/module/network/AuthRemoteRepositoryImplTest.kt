package com.example.feature.auth.module.network

import com.example.auth.model.AuthError
import com.example.auth.model.AuthField
import com.example.domain.Result
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/** The wire format is the relay server's (server/chat-relay/src/http/routes/auth.ts). */
class AuthRemoteRepositoryImplTest {

    private val server = MockWebServer().apply { start() }
    private val repo = AuthRemoteRepositoryImpl(
        Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(AuthApi::class.java)
    )

    @After
    fun tearDown() = server.shutdown()

    private fun error(status: Int, code: String) =
        MockResponse().setResponseCode(status)
            .setBody("""{"error":{"code":"$code","message":"m"}}""")

    @Test
    fun `a token bundle becomes a grant`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"tokenType":"Bearer","accessToken":"a","accessExpiresAt":10,"refreshToken":"r",
                   "refreshExpiresAt":20,"user":{"id":"u1","email":"sam@example.test","displayName":"Sam"},
                   "yelp":{"apiKey":"y","expiresAt":10}}"""
            )
        )

        val grant = (repo.login("sam@example.test", "pw", "dev-1") as Result.Success).data

        assertEquals("a", grant.accessToken)
        assertEquals("r", grant.refreshToken)
        assertEquals("Sam", grant.user.displayName)
        assertEquals("y", grant.yelpApiKey)
        val sent = server.takeRequest()
        assertEquals("/v1/auth/login", sent.path)
        assertEquals(
            """{"email":"sam@example.test","password":"pw","deviceId":"dev-1"}""",
            sent.body.readUtf8()
        )
    }

    @Test
    fun `no yelp key from the server means none`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"accessToken":"a","accessExpiresAt":10,"refreshToken":"r","refreshExpiresAt":20,
                   "user":{"id":"u1","email":"e","displayName":"Sam"},"yelp":null}"""
            )
        )
        assertNull((repo.refresh("r") as Result.Success).data.yelpApiKey)
    }

    @Test
    fun `server error codes map to typed errors`() = runTest {
        server.enqueue(error(401, "invalid_credentials"))
        assertEquals(Result.Error(AuthError.InvalidCredentials), repo.login("e", "p", "d"))

        server.enqueue(error(409, "email_taken"))
        assertEquals(Result.Error(AuthError.EmailTaken), repo.register("e", "p", "n", "d"))

        server.enqueue(error(400, "invalid_display_name"))
        assertEquals(
            Result.Error(AuthError.Validation(AuthField.DISPLAY_NAME)),
            repo.register("e", "p", "n", "d")
        )

        server.enqueue(error(401, "session_revoked"))
        assertEquals(Result.Error(AuthError.SessionExpired), repo.refresh("r"))

        server.enqueue(error(429, "rate_limited").setHeader("Retry-After", "17"))
        assertEquals(Result.Error(AuthError.RateLimited(17)), repo.login("e", "p", "d"))
    }

    @Test
    fun `an unreachable server is a network error`() = runTest {
        server.shutdown()
        assertEquals(Result.Error(AuthError.Network), repo.login("e", "p", "d"))
    }

    @Test
    fun `a bundle missing a token is rejected`() = runTest {
        server.enqueue(MockResponse().setBody("""{"user":{"id":"u1","email":"e","displayName":"Sam"}}"""))
        assertEquals(
            Result.Error(AuthError.Server("malformed_response", null)),
            repo.login("e", "p", "d")
        )
    }

    private val bundle =
        """{"accessToken":"a","accessExpiresAt":10,"refreshToken":"r","refreshExpiresAt":20,
        "user":{"id":"u1","email":"e","displayName":"Sam"},"yelp":null}"""

    @Test
    fun `register sends the idempotency key as a header, and none without one`() = runTest {
        server.enqueue(MockResponse().setResponseCode(201).setBody(bundle))
        server.enqueue(MockResponse().setResponseCode(201).setBody(bundle))

        repo.register(
            "sam@example.test",
            "pw-long-enough",
            "Sam",
            "dev-1",
            idempotencyKey = "key-0001"
        )
        repo.register("sam@example.test", "pw-long-enough", "Sam", "dev-1", idempotencyKey = null)

        assertEquals("key-0001", server.takeRequest().getHeader("Idempotency-Key"))
        assertNull(server.takeRequest().getHeader("Idempotency-Key"))
    }

    @Test
    fun `idempotency answers map to typed errors`() = runTest {
        server.enqueue(error(409, "request_in_progress"))
        assertEquals(
            Result.Error(AuthError.RequestInProgress),
            repo.register("e", "p", "n", "d", "key-0001")
        )
        // A replay whose password doesn't match the account the first attempt created: that email is taken.
        server.enqueue(error(422, "idempotency_key_reused"))
        assertEquals(
            Result.Error(AuthError.EmailTaken),
            repo.register("e", "p", "n", "d", "key-0001")
        )
    }
}
