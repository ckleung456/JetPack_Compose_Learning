package com.example.myapplication.buildlogic

import java.net.URI

data class ServerEndpoints(
    val apiBaseUrl: String,
    val webSocketUrl: String,
    val pins: List<String>, // SHA-256 public-key pins, `sha256/<base64 of 32 bytes>`.
)

/** At least the live key and a spare, so a key can be replaced without breaking installed apps. */
const val MIN_SERVER_PINS = 2

private val PIN = Regex("^sha256/[A-Za-z0-9+/]{43}=$")

/**
 * What is wrong with [endpoints] for a build that must use TLS (staging, release): plain http/ws URLs, too few pins,
 * or a pin that isn't an SHA-256 key hash. Empty when they're fine. Debug builds skip this: they talk to the local
 * server over plain HTTP.
 */
fun secureEndpointProblems(endpoints: ServerEndpoints): List<String> = buildList {
    fun scheme(url: String) = runCatching { URI(url).scheme?.lowercase() }.getOrNull()
    fun hasHost(url: String) = runCatching { !URI(url).host.isNullOrBlank() }.getOrDefault(false)

    if (scheme(endpoints.apiBaseUrl) != "https" || !hasHost(endpoints.apiBaseUrl)) {
        add("API URL must be https://host/…, was \"${endpoints.apiBaseUrl}\"")
    } else if (!endpoints.apiBaseUrl.endsWith("/")) {
        add("API URL must end with \"/\", was \"${endpoints.apiBaseUrl}\"")
    }
    if (scheme(endpoints.webSocketUrl) != "wss" || !hasHost(endpoints.webSocketUrl)) {
        add("WebSocket URL must be wss://host/…, was \"${endpoints.webSocketUrl}\"")
    }
    if (endpoints.pins.size < MIN_SERVER_PINS) {
        add("needs at least $MIN_SERVER_PINS pins (the live key and a spare), had ${endpoints.pins.size}")
    }
    endpoints.pins.filterNot { PIN.matches(it) }.forEach { add("not a sha256/ pin: \"$it\"") }
    if (endpoints.pins.toSet().size != endpoints.pins.size) add("the pins must be different keys")
}

/**
 * Hosts a debug build may always reach over cleartext: the development machine as the emulator sees it, and the
 * device itself (with `adb reverse`).
 */
val BUILT_IN_CLEARTEXT_HOSTS = listOf("10.0.2.2", "localhost", "127.0.0.1")

/**
 * The hosts [endpoints] reach over plain http:// or ws://, lowercased, IPv6 without brackets. https/wss URLs add
 * nothing: they don't need cleartext.
 */
fun cleartextHosts(endpoints: ServerEndpoints): List<String> =
    listOf(endpoints.apiBaseUrl, endpoints.webSocketUrl).mapNotNull { url ->
        val uri = runCatching { URI(url) }.getOrNull() ?: return@mapNotNull null
        if (uri.scheme?.lowercase() !in setOf("http", "ws")) return@mapNotNull null
        uri.host?.removeSurrounding("[", "]")?.lowercase()?.takeIf { it.isNotBlank() }
    }.distinct()

private val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
private val LOCAL_NAME_SUFFIXES = listOf(".local", ".lan", ".home.arpa", ".internal")

/**
 * Whether [host] can only be on the local network: loopback, a private or link-local address (IPv4 10/8,
 * 172.16/12, 192.168/16, 169.254/16; IPv6 fc00::/7, fe80::/10), or a local name (no dot, or .local, .lan, .home.arpa,
 * .internal). Literals are parsed without a DNS lookup; names are never resolved.
 */
fun isLocalNetworkHost(host: String): Boolean {
    val h = host.lowercase().removeSurrounding("[", "]")
    if (IPV4.matches(h) || ':' in h) {
        if (IPV4.matches(h) && h.split('.').any { it.toInt() > 255 }) return false
        val address = runCatching { java.net.InetAddress.getByName(h) }.getOrNull() ?: return false
        val uniqueLocalV6 = address is java.net.Inet6Address && (address.address[0].toInt() and 0xfe) == 0xfc
        return address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress || uniqueLocalV6
    }
    return h.isNotEmpty() && ('.' !in h || LOCAL_NAME_SUFFIXES.any { h.endsWith(it) })
}

/**
 * What is wrong with letting a debug build use cleartext to [hosts]: any host that may be on the internet, where
 * tokens and passwords would travel unencrypted. Empty when they're all local.
 */
fun cleartextHostProblems(hosts: List<String>): List<String> = hosts.filterNot(::isLocalNetworkHost).map { host ->
    "plain http:// or ws:// to \"$host\", which may be on the internet. Use https:// and wss:// for it, or a " +
            "local address: a private IP (10.x, 172.16-31.x, 192.168.x), localhost, or a .local/.lan name"
}
