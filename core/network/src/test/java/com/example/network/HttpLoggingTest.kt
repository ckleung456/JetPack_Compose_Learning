package com.example.network

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.logging.HttpLoggingInterceptor
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpLoggingTest {
    private val server = MockWebServer()

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun `credentials are redacted even at BODY level`() {
        server.enqueue(MockResponse().setBody("ok").addHeader("Set-Cookie", "session=server-secret"))
        val lines = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor(HttpLogging.interceptor(HttpLoggingInterceptor.Level.BODY) { lines += it })
            .build()

        client.newCall(
            Request.Builder().url(server.url("/search"))
                .header("Authorization", "Bearer yelp-secret")
                .header("Cookie", "id=cookie-secret")
                .header("X-Trace", "visible")
                .build()
        ).execute().close()

        val log = lines.joinToString("\n")
        listOf("yelp-secret", "cookie-secret", "server-secret").forEach { assertFalse(it, log.contains(it)) }
        assertTrue(log.contains("Authorization: ██"))
        assertTrue(log.contains("X-Trace: visible"))
    }
}
