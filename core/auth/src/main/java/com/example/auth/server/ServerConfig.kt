package com.example.auth.server

import okhttp3.CertificatePinner
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Where the app's own server is, and the keys it may present. Set per build type by the app (debug: the local server
 * over plain HTTP, no pins; staging and release: https/wss with at least two pins, checked when the app is built).
 *
 * [pins] are SHA-256 hashes of the server's public key (`sha256/<base64>`), the live key first, then a spare that
 * isn't served yet: when the live key must be replaced, the server switches to the spare and installed apps keep
 * working. See docs/features/auth.md, "TLS and certificate pinning".
 *
 * [serverOnly]: staging and release always use the server. There's no server question, no no-server mode, and no
 * server option in Settings or the assistant. Only debug can choose, so both modes can be tried there.
 */
data class ServerConfig(
    val apiBaseUrl: String, // REST API base URL, ending with "/"
    val webSocketUrl: String,
    val pins: List<String>,
    val serverOnly: Boolean = false,
) {
    companion object {
        fun parsePins(value: String): List<String> =
            value.split(',').map { it.trim() }.filter { it.isNotEmpty() }

        private fun String.toHttpScheme() =
            replaceFirst(Regex("^ws(s?)://", RegexOption.IGNORE_CASE), "http$1://")
    }

    /** The hosts the pins apply to: the server's, never a third party's (Yelp, image hosts, push services). */
    val hosts: Set<String>
        get() = listOf(apiBaseUrl, webSocketUrl.toHttpScheme())
            .mapNotNull { it.toHttpUrlOrNull()?.host }
            .toSet()

    /** The pinner for the server's hosts, or null without pins (debug). */
    fun certificatePinner(): CertificatePinner? {
        if (pins.isEmpty()) return null
        return CertificatePinner.Builder().apply {
            for (host in hosts) {
                add(
                    pattern = host,
                    *this@ServerConfig.pins.toTypedArray()
                )
            }
        }.build()
    }
}
