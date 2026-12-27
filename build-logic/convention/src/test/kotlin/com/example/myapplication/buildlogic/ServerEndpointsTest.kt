package com.example.myapplication.buildlogic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerEndpointsTest {

    private val live = "sha256/" + "A".repeat(43) + "="
    private val spare = "sha256/" + "B".repeat(43) + "="
    private val good = ServerEndpoints("https://chat.example.com/", "wss://chat.example.com/ws", listOf(live, spare))

    @Test
    fun `https and wss with the live key and a spare pass`() {
        assertEquals(emptyList<String>(), secureEndpointProblems(good))
    }

    @Test
    fun `plain http or ws is refused`() {
        val problems = secureEndpointProblems(good.copy(apiBaseUrl = "http://10.0.2.2:8080/", webSocketUrl = "ws://10.0.2.2:8080/ws"))
        assertEquals(2, problems.size)
        assertTrue(problems[0].startsWith("API URL must be https"))
        assertTrue(problems[1].startsWith("WebSocket URL must be wss"))
    }

    @Test
    fun `the API URL must end with a slash, and both need a host`() {
        assertTrue(secureEndpointProblems(good.copy(apiBaseUrl = "https://chat.example.com")).single().contains("end with"))
        assertEquals(2, secureEndpointProblems(good.copy(apiBaseUrl = "https:///", webSocketUrl = "wss:///ws")).size)
    }

    @Test
    fun `needs two different, well-formed pins`() {
        assertTrue(secureEndpointProblems(good.copy(pins = listOf(live))).single().contains("at least 2 pins"))
        assertTrue(secureEndpointProblems(good.copy(pins = listOf(live, live))).single().contains("different keys"))
        assertTrue(secureEndpointProblems(good.copy(pins = listOf(live, "sha1/abc"))).single().contains("not a sha256/ pin"))
        assertEquals(1, secureEndpointProblems(good.copy(pins = emptyList())).size)
    }
}
