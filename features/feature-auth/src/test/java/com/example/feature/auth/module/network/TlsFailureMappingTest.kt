package com.example.feature.auth.module.network

import com.example.auth.model.AuthError
import com.example.auth.server.ServerConfig
import com.example.domain.Result
import kotlinx.coroutines.test.runTest
import okhttp3.CertificatePinner
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/** Auth calls and the server check against a TLS server whose key isn't the pinned one. */
class TlsFailureMappingTest {

    private val ca = HeldCertificate.Builder().certificateAuthority(0).build()
    private val serverCert = HeldCertificate.Builder()
        .addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").signedBy(ca)
        .build()
    private val server = MockWebServer().apply {
        useHttps(
            HandshakeCertificates.Builder().heldCertificate(serverCert, ca.certificate).build()
                .sslSocketFactory(), false
        )
        start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun retrofit(pins: List<String>): Retrofit {
        val config = ServerConfig(server.url("/").toString(), server.url("/ws").toString(), pins)
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(ca.certificate).build()
        val client = OkHttpClient.Builder()
            .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
            .apply { config.certificatePinner()?.let { certificatePinner(it) } }
            .build()
        return Retrofit.Builder().baseUrl(config.apiBaseUrl).client(client)
            .addConverterFactory(GsonConverterFactory.create()).build()
    }

    private val wrongPins =
        listOf("sha256/" + "A".repeat(43) + "=", "sha256/" + "B".repeat(43) + "=")
    private val rightPins = listOf(CertificatePinner.pin(serverCert.certificate), wrongPins[0])

    @Test
    fun `a sign-in to an unpinned key is an insecure connection, not offline, and sends nothing`() =
        runTest {
            val repo = AuthRemoteRepositoryImpl(retrofit(wrongPins).create(AuthApi::class.java))

            assertEquals(Result.Error(AuthError.InsecureConnection), repo.login("e", "p", "d"))
            assertEquals(0, server.requestCount)
        }

    @Test
    fun `the server check tells a key that isn't pinned from a server that is down`() = runTest {
        server.enqueue(MockResponse().setBody("ok"))
        val pinned =
            ServerHealthRepositoryImpl(retrofit(rightPins).create(HealthApi::class.java), "url")
        assertEquals(ServerReachability.REACHABLE, pinned.check())

        val unpinned =
            ServerHealthRepositoryImpl(retrofit(wrongPins).create(HealthApi::class.java), "url")
        assertEquals(ServerReachability.INSECURE, unpinned.check())

        server.shutdown()
        assertEquals(ServerReachability.UNREACHABLE, pinned.check())
    }
}
