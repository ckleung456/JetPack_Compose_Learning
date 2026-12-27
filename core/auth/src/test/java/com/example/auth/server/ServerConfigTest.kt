package com.example.auth.server

import com.example.auth.network.isInsecureConnection
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.UnknownServiceException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

class ServerConfigTest {

    private val tls = TestTls()
    private val server = tls.startServer()

    @After
    fun tearDown() = server.shutdown()

    private fun config(vararg pins: String) = ServerConfig(
        apiBaseUrl = server.url("/").toString(),
        webSocketUrl = server.url("/ws").toString().replaceFirst("https", "wss"),
        pins = pins.toList(),
    )

    /** A CA the server's certificate doesn't chain to (e.g. an interceptor's own). */
    private val otherCa = okhttp3.tls.HeldCertificate.Builder().certificateAuthority(0).commonName("other CA").build()

    private fun get(config: ServerConfig, trusted: Boolean = true): Int =
        tls.client(config.certificatePinner(), trusted = if (trusted) tls.ca else otherCa)
            .newCall(Request.Builder().url(config.apiBaseUrl + "healthz").build())
            .execute().use { it.code }

    @Test
    fun `connects when the server's key is pinned, the spare alongside it`() {
        server.enqueue(MockResponse())

        assertEquals(200, get(config(TestTls.pinOf(tls.serverKey), TestTls.pinOf(tls.spareKey))))
    }

    @Test
    fun `refuses a server whose key isn't pinned, even with a trusted certificate`() {
        server.enqueue(MockResponse())
        try {
            get(config(TestTls.pinOf(tls.spareKey), "sha256/" + "A".repeat(43) + "="))
            fail("connected to an unpinned key")
        } catch (e: IOException) {
            assertTrue(e is SSLPeerUnverifiedException)
            assertTrue(e.isInsecureConnection())
        }
        assertEquals(0, server.requestCount) // nothing was sent
    }

    @Test
    fun `refuses a certificate from an untrusted CA, pinned or not`() {
        server.enqueue(MockResponse())
        try {
            get(config(TestTls.pinOf(tls.serverKey), TestTls.pinOf(tls.spareKey)), trusted = false)
            fail("connected to an untrusted certificate")
        } catch (e: IOException) {
            assertTrue(e.isInsecureConnection())
        }
    }

    @Test
    fun `without pins (debug) there is no pinner`() {
        assertNull(config().certificatePinner())
    }

    @Test
    fun `pins the API and WebSocket hosts only`() {
        val config = ServerConfig("https://api.example.com/", "wss://chat.example.com/ws", listOf("sha256/" + "A".repeat(43) + "="))
        assertEquals(setOf("api.example.com", "chat.example.com"), config.hosts)
        val pinned = config.certificatePinner()!!.pins.map { it.pattern }.toSet()
        assertEquals(setOf("api.example.com", "chat.example.com"), pinned)
    }

    @Test
    fun `parses the comma-separated pins from build config`() {
        assertEquals(listOf("sha256/a", "sha256/b"), ServerConfig.parsePins(" sha256/a, ,sha256/b "))
        assertEquals(emptyList<String>(), ServerConfig.parsePins(""))
    }

    @Test
    fun `tells verification failures from being offline`() {
        assertTrue(SSLHandshakeException("bad certificate").isInsecureConnection())
        assertTrue(IOException("wrapped", CertificateException("expired")).isInsecureConnection())
        assertTrue(UnknownServiceException("CLEARTEXT communication to x not permitted by network security policy").isInsecureConnection())
        assertEquals(false, IOException("connection reset").isInsecureConnection())
        assertEquals(false, UnknownServiceException("other").isInsecureConnection())
    }
}
