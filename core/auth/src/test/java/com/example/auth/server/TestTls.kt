package com.example.auth.server

import okhttp3.CertificatePinner
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate

/**
 * A server with a certificate from a test CA, as in production: [serverKey]'s certificate is what it presents, and
 * [pinOf] gives a key's pin the way `npm run tls:pin` does.
 */
class TestTls {
    val ca: HeldCertificate = HeldCertificate.Builder().certificateAuthority(0).commonName("test CA").build()
    val serverKey: HeldCertificate = HeldCertificate.Builder()
        .commonName("localhost")
        .addSubjectAlternativeName("localhost")
        .addSubjectAlternativeName("127.0.0.1")
        .signedBy(ca)
        .build()
    /** A key that never serves: the spare. */
    val spareKey: HeldCertificate = HeldCertificate.Builder().commonName("spare").build()

    fun startServer(): MockWebServer = MockWebServer().apply {
        useHttps(HandshakeCertificates.Builder().heldCertificate(serverKey, ca.certificate).build().sslSocketFactory(), false)
        start()
    }

    /** A client that trusts [trusted] (the test CA by default), with [pinner] on top. */
    fun client(pinner: CertificatePinner?, trusted: HeldCertificate = ca): OkHttpClient {
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(trusted.certificate).build()
        return OkHttpClient.Builder()
            .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
            .apply { pinner?.let { certificatePinner(it) } }
            .build()
    }

    companion object {
        fun pinOf(key: HeldCertificate): String = CertificatePinner.pin(key.certificate)
    }
}
