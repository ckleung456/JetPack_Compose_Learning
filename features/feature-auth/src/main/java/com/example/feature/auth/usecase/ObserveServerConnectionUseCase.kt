package com.example.feature.auth.usecase

import android.util.Log
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.ServerConnection
import com.example.feature.auth.model.domain.ServerConnectionInput
import com.example.feature.auth.module.network.ServerHealthRepository
import com.example.feature.auth.module.network.ServerReachability
import com.example.network.connectivity.NetworkMonitor
import com.example.shared.lib.FlowUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * Follows whether the server can be reached, for the sign-in screens' connection banner:
 * - checks once ([ServerConnectionInput.checkFirst]), or starts as unreachable after a request failed;
 * - reachable: done;
 * - unreachable: waits until the network goes from offline to online, then checks again, and so on. No polling: with
 *   the network up and the server down, only Retry (collecting again) checks again.
 *
 * A failed pin or certificate check is reported as [ServerConnection.INSECURE] and logged; the banner shows it like any
 * connection problem.
 */
class ObserveServerConnectionUseCase @Inject constructor(
    private val health: ServerHealthRepository,
    private val network: NetworkMonitor,
) : FlowUseCase<ServerConnectionInput, ServerConnection, ServerConnection>() {
    companion object {
        private const val TAG = "ServerConnection"
    }

    override suspend fun flowWork(input: ServerConnectionInput): Flow<ServerConnection> = flow {
        var check = input.checkFirst
        while (true) {
            val connection = if (check) {
                emit(ServerConnection.CHECKING)
                health.check().toConnection()
            } else {
                ServerConnection.UNREACHABLE
            }
            emit(connection)
            if (connection == ServerConnection.REACHABLE) return@flow
            if (check) Log.w(TAG, "${health.serverUrl} is $connection")
            awaitNetworkBack()
            check = true
        }
    }

    override suspend fun onSucceedDataHandling(intermediate: ServerConnection) =
        UseCaseOutputWithStatus.Success(intermediate)

    /** Returns once the network goes from offline to online (at once if it's offline now and comes back). */
    private suspend fun awaitNetworkBack() {
        network.isOnline.dropWhile { online -> online }.first { online -> online }
    }

    private fun ServerReachability.toConnection() = when (this) {
        ServerReachability.REACHABLE -> ServerConnection.REACHABLE
        ServerReachability.UNREACHABLE -> ServerConnection.UNREACHABLE
        ServerReachability.INSECURE -> ServerConnection.INSECURE
    }
}
