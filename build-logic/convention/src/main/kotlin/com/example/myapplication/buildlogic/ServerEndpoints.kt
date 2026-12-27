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
