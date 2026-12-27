package com.example.auth.network

import java.net.UnknownServiceException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

private const val MAX_CAUSES = 8
private const val CLEAR_TEXT = "CLEARTEXT"

/**
 * Whether this failure means the server couldn't be verified, rather than reached: its key isn't one of the pins, its
 * certificate isn't trusted or isn't for this host, or the network security config refused plain HTTP. Retrying
 * won't help, and it may be an attack, so callers report it as its own error instead of "offline".
 */
fun Throwable.isInsecureConnection(): Boolean =
    generateSequence(this) { it.cause }.take(MAX_CAUSES).any { e ->
        e is SSLPeerUnverifiedException ||
                e is SSLHandshakeException ||
                e is CertificateException ||
                (e is UnknownServiceException && e.message.orEmpty()
                    .contains(CLEAR_TEXT, ignoreCase = true))
    }
