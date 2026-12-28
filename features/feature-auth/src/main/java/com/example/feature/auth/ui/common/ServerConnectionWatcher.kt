package com.example.feature.auth.ui.common

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.ConnectionBanner
import com.example.feature.auth.model.domain.ServerConnection
import com.example.feature.auth.model.domain.ServerConnectionInput
import com.example.feature.auth.usecase.ObserveServerConnectionUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import javax.inject.Inject

/**
 * The sign-in screens' connection banner, shared by the Login and Register ViewModels (one per ViewModel: not scoped).
 * It runs [ObserveServerConnectionUseCase] in the ViewModel's scope and turns what it reports into the banner:
 * - checking on open: nothing shown yet, so a working connection never flashes the banner;
 * - unreachable (or unverified): [ConnectionBanner.SHOWN], until a check succeeds;
 * - checking again (Retry, or the network came back): [ConnectionBanner.RETRYING];
 * - reachable: hidden.
 */
class ServerConnectionWatcher @Inject constructor(
    private val observeServerConnection: ObserveServerConnectionUseCase,
) {
    private val _banner = MutableStateFlow<ConnectionBanner?>(null)
    val banner: StateFlow<ConnectionBanner?> = _banner.asStateFlow()

    private val _connection = MutableStateFlow<ServerConnection?>(null)
    val connection: StateFlow<ServerConnection?> = _connection.asStateFlow()

    private var watching: Job? = null

    fun start(scope: CoroutineScope) = watch(scope, checkFirst = true)

    /** The banner's Retry: check now, unless a check is already running. */
    fun retry(scope: CoroutineScope) {
        if (_connection.value == ServerConnection.CHECKING) return
        watch(scope, checkFirst = true)
    }

    /** A request failed for lack of a connection: show the banner and wait for the network to come back. */
    fun onConnectionFailed(scope: CoroutineScope) = watch(scope, checkFirst = false)

    private fun watch(scope: CoroutineScope, checkFirst: Boolean) {
        watching?.cancel()
        watching =
            observeServerConnection(
                input = ServerConnectionInput(checkFirst = checkFirst)
            ).onEach { output ->
                when (output) {
                    is UseCaseOutputWithStatus.Progress -> Unit
                    is UseCaseOutputWithStatus.Success -> report(output.result)
                    // The use case only fails on a bug; treat it as a connection problem, so Retry is offered.
                    is UseCaseOutputWithStatus.Failed -> report(ServerConnection.UNREACHABLE)
                }
            }.launchIn(scope)
    }

    private fun report(connection: ServerConnection) {
        _connection.value = connection
        _banner.value = when (connection) {
            ServerConnection.REACHABLE -> null
            ServerConnection.UNREACHABLE, ServerConnection.INSECURE -> ConnectionBanner.SHOWN
            ServerConnection.CHECKING -> if (_banner.value == null) null else ConnectionBanner.RETRYING
        }
    }
}
