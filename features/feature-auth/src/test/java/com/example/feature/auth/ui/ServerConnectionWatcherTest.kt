package com.example.feature.auth.ui

import com.example.feature.auth.FakeNetworkMonitor
import com.example.feature.auth.FakeServerHealth
import com.example.feature.auth.model.domain.ConnectionBanner
import com.example.feature.auth.model.domain.ServerConnection
import com.example.feature.auth.ui.common.ServerConnectionWatcher
import com.example.feature.auth.usecase.ObserveServerConnectionUseCase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ServerConnectionWatcherTest {
    private val health = FakeServerHealth()
    private val network = FakeNetworkMonitor()
    private val watcher = ServerConnectionWatcher(ObserveServerConnectionUseCase(health, network))

    @Test
    fun `checking on open shows nothing, then a reachable server keeps it hidden`() =
        runTest(UnconfinedTestDispatcher()) {
            health.gate = CompletableDeferred()
            watcher.start(backgroundScope)
            assertEquals(ServerConnection.CHECKING, watcher.connection.value)
            assertNull(watcher.banner.value)

            health.gate!!.complete(Unit)
            assertEquals(ServerConnection.REACHABLE, watcher.connection.value)
            assertNull(watcher.banner.value)
        }

    @Test
    fun `a check that throws shows the banner, so Retry is offered`() = runTest(UnconfinedTestDispatcher()) {
        health.failure = IllegalStateException("bug")
        watcher.start(backgroundScope)
        assertEquals(ConnectionBanner.SHOWN, watcher.banner.value)
        assertEquals(ServerConnection.UNREACHABLE, watcher.connection.value)

        health.failure = null
        watcher.retry(backgroundScope)
        assertNull(watcher.banner.value)
    }

    @Test
    fun `a failed request shows the banner without checking, and the network coming back clears it`() =
        runTest(UnconfinedTestDispatcher()) {
            watcher.onConnectionFailed(backgroundScope)
            assertEquals(ConnectionBanner.SHOWN, watcher.banner.value)
            assertEquals(0, health.checks)

            network.state.value = false
            network.state.value = true
            assertNull(watcher.banner.value)
            assertEquals(1, health.checks)
        }

    @Test
    fun `starting again replaces the running watch instead of adding one`() = runTest(UnconfinedTestDispatcher()) {
        health.reachable = false
        watcher.start(backgroundScope)
        watcher.retry(backgroundScope)
        assertEquals(2, health.checks)

        health.reachable = true
        network.state.value = false
        network.state.value = true
        assertEquals(3, health.checks) // one watch checked; a leftover one would make it 4
        assertNull(watcher.banner.value)
    }
}
