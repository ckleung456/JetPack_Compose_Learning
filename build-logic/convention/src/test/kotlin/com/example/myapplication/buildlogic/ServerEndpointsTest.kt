package com.example.myapplication.buildlogic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun `cleartext hosts come from http and ws URLs only`() {
        assertEquals(
            listOf("192.168.1.20"),
            cleartextHosts(ServerEndpoints("http://192.168.1.20:8080/", "ws://192.168.1.20:8080/ws", emptyList())),
        )
        assertEquals(
            listOf("mylaptop.local", "10.0.0.5"),
            cleartextHosts(ServerEndpoints("HTTP://MyLaptop.local:8080/", "ws://10.0.0.5:8080/ws", emptyList())),
        )
        assertEquals(listOf("::1"), cleartextHosts(ServerEndpoints("http://[::1]:8080/", "wss://chat.example.com/ws", emptyList())))
        assertEquals(emptyList<String>(), cleartextHosts(good))
        assertEquals(emptyList<String>(), cleartextHosts(ServerEndpoints("", "not a url", emptyList())))
    }

    @Test
    fun `loopback, private and link-local addresses are local`() {
        for (host in listOf(
            "127.0.0.1", "127.8.9.1", "10.0.2.2", "10.0.3.2", "10.255.255.255", "172.16.0.1", "172.31.255.254",
            "192.168.1.20", "169.254.10.1", "::1", "fe80::1", "fd12:3456::1", "fc00::1", "[::1]",
        )) assertTrue(host, isLocalNetworkHost(host))
    }

    @Test
    fun `public addresses and the edges of the private ranges are not`() {
        for (host in listOf(
            "8.8.8.8", "172.15.255.255", "172.32.0.1", "192.169.0.1", "11.0.0.1", "100.64.0.1", "999.1.1.1",
            "2001:4860:4860::8888", "2606:4700::1111",
        )) assertFalse(host, isLocalNetworkHost(host))
    }

    @Test
    fun `local names pass and internet names don't, without looking them up`() {
        for (host in listOf("localhost", "mylaptop", "mylaptop.local", "pi.lan", "nas.home.arpa", "dev.internal"))
            assertTrue(host, isLocalNetworkHost(host))
        for (host in listOf("api.example.com", "local.example.com", "lan.example.org", "localhost.attacker.com", ""))
            assertFalse(host, isLocalNetworkHost(host))
    }

    @Test
    fun `only hosts that may be on the internet are problems`() {
        assertEquals(emptyList<String>(), cleartextHostProblems(BUILT_IN_CLEARTEXT_HOSTS + "192.168.1.20"))
        val problems = cleartextHostProblems(listOf("192.168.1.20", "api.example.com"))
        assertTrue(problems.single(), problems.single().contains("\"api.example.com\""))
    }
}
