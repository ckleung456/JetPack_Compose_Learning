package com.example.feature.auth.usecase

import app.cash.turbine.test
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.auth.FakeNetworkMonitor
import com.example.feature.auth.FakeServerHealth
import com.example.feature.auth.model.domain.ServerConnection
import com.example.feature.auth.model.domain.ServerConnectionInput
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ObserveServerConnectionUseCaseTest {
    private val health = FakeServerHealth()
    private val network = FakeNetworkMonitor()
    private val useCase = ObserveServerConnectionUseCase(health, network)

    private fun connections(checkFirst: Boolean = true) =
        useCase(ServerConnectionInput(checkFirst)).filterIsInstance<Success<ServerConnection>>().map { it.result }

    @Test
    fun `a reachable server is checked once and that's it`() = runTest {
        val outputs = useCase(ServerConnectionInput(checkFirst = true)).toList()

        assertTrue(outputs.first() is Progress)
        assertEquals(
            listOf(ServerConnection.CHECKING, ServerConnection.REACHABLE),
            outputs.drop(1).map { (it as Success).result }
        )
        assertEquals(1, health.checks)
    }

    @Test
    fun `an unreachable server is checked again when the network comes back, not before`() = runTest {
        health.reachable = false
        connections().test {
            assertEquals(ServerConnection.CHECKING, awaitItem())
            assertEquals(ServerConnection.UNREACHABLE, awaitItem())
            expectNoEvents() // network up, server down: no polling

            health.reachable = true
            network.state.value = false
            expectNoEvents()
            network.state.value = true

            assertEquals(ServerConnection.CHECKING, awaitItem())
            assertEquals(ServerConnection.REACHABLE, awaitItem())
            awaitComplete()
        }
        assertEquals(2, health.checks)
    }

    @Test
    fun `offline from the start, it checks as soon as the network is up`() = runTest {
        health.reachable = false
        network.state.value = false
        connections().test {
            assertEquals(ServerConnection.CHECKING, awaitItem())
            assertEquals(ServerConnection.UNREACHABLE, awaitItem())

            health.reachable = true
            network.state.value = true

            assertEquals(ServerConnection.CHECKING, awaitItem())
            assertEquals(ServerConnection.REACHABLE, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `after a failed request it starts unreachable and doesn't check until the network is back`() = runTest {
        connections(checkFirst = false).test {
            assertEquals(ServerConnection.UNREACHABLE, awaitItem())
            assertEquals(0, health.checks)

            network.state.value = false
            network.state.value = true

            assertEquals(ServerConnection.CHECKING, awaitItem())
            assertEquals(ServerConnection.REACHABLE, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `a server that can't be verified is reported as such`() = runTest {
        health.insecure = true
        connections().test {
            assertEquals(ServerConnection.CHECKING, awaitItem())
            assertEquals(ServerConnection.INSECURE, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }
}
