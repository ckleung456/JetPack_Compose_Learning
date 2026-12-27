package com.example.feature.chat.module.network

import com.example.auth.server.ServerConfig
import com.example.feature.chat.model.network.ChatMembershipApi
import okhttp3.CertificatePinner
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/** A MockWebServer over TLS with a test CA, and clients that pin its key, or another one. */
class PinnedTlsServer {
    private val ca = HeldCertificate.Builder().certificateAuthority(0).build()
    private val cert = HeldCertificate.Builder()
        .addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").signedBy(ca).build()
    val server = MockWebServer().apply {
        useHttps(HandshakeCertificates.Builder().heldCertificate(cert, ca.certificate).build().sslSocketFactory(), false)
        start()
    }

    private val otherPin = "sha256/" + "A".repeat(43) + "="

    fun config(pinned: Boolean) = ServerConfig(
        apiBaseUrl = server.url("/").toString(),
        webSocketUrl = server.url("/ws").toString().replaceFirst("https", "wss"),
        pins = if (pinned) listOf(CertificatePinner.pin(cert.certificate), otherPin) else listOf(otherPin, otherPin.replace('A', 'B')),
    )

    /** Trusts the test CA (so only the pin decides), with the pins of [pinned]. */
    fun client(pinned: Boolean): OkHttpClient {
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(ca.certificate).build()
        return OkHttpClient.Builder()
            .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
            .certificatePinner(config(pinned).certificatePinner()!!)
            .build()
    }

    fun api(pinned: Boolean): ChatMembershipApi = Retrofit.Builder()
        .baseUrl(config(pinned).apiBaseUrl)
        .client(client(pinned))
        .addConverterFactory(GsonConverterFactory.create())
        .build()
        .create(ChatMembershipApi::class.java)
}
