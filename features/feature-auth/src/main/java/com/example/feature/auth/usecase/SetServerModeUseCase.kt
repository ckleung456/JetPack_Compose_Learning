package com.example.feature.auth.usecase

import com.example.feature.auth.module.network.ServerReachability
import com.example.auth.mode.AppMode
import com.example.auth.mode.ServerModeRepository
import com.example.auth.server.ServerConfig
import com.example.auth.model.SessionState
import com.example.auth.session.AccountActions
import com.example.auth.session.SessionStateProvider
import com.example.domain.ErrorExcept
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.ServerCheck
import com.example.feature.auth.model.domain.ServerModeError
import com.example.feature.auth.module.network.ServerCheckTracker
import com.example.feature.auth.module.network.ServerHealthRepository
import com.example.shared.lib.FlowUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

class SetServerModeUseCase @Inject constructor(
    private val modes: ServerModeRepository,
    private val sessions: SessionStateProvider,
    private val account: AccountActions,
    private val checks: ServerCheckTracker,
    private val health: ServerHealthRepository,
    private val config: ServerConfig,
) : FlowUseCase<AppMode, AppMode, AppMode>() {

    override fun isValidInput(input: AppMode) = input != AppMode.UNSET

    override suspend fun flowWork(input: AppMode): Flow<AppMode> = flow {
        when (input) {
            AppMode.SERVER -> checkServer()
            AppMode.LOCAL -> {
                // Staging and release have no no-server mode, whoever asks; refused before anyone is signed out.
                if (config.serverOnly) throw ErrorExcept(ServerModeError.ServerOnly)
                checks.set(ServerCheck.IDLE)
                // Wait for the stored session to be read: a session still loading would otherwise be skipped here and
                // then restored as signed in, leaving an account token behind while serverless.
                val session = sessions.state.first { it !is SessionState.Loading }
                if (session is SessionState.SignedIn) {
                    account.signOut(everywhere = false)
                }
            }

            AppMode.UNSET -> Unit
        }
        modes.setMode(mode = input)
        emit(input)
    }

    override suspend fun onSucceedDataHandling(intermediate: AppMode) =
        UseCaseOutputWithStatus.Success(intermediate)

    /**
     * Reports the check through [ServerCheckTracker], which the gate shows ("checking", "can't reach"). The tracker is
     * a singleton, so it is always reset when the check ends, also when the caller is canceled (its screen closed) or
     * the check throws; otherwise a later screen would show "checking" with its buttons disabled for good.
     */
    private suspend fun checkServer() {
        checks.set(check = ServerCheck.CHECKING)
        var outcome = ServerCheck.IDLE
        try {
            when (health.check()) {
                ServerReachability.REACHABLE -> Unit
                ServerReachability.UNREACHABLE -> {
                    outcome = ServerCheck.UNREACHABLE
                    throw ErrorExcept(ServerModeError.Unreachable(health.serverUrl))
                }

                ServerReachability.INSECURE -> {
                    outcome = ServerCheck.INSECURE
                    throw ErrorExcept(
                        ServerModeError.Unreachable(
                            health.serverUrl,
                            insecure = true
                        )
                    )
                }
            }
        } finally {
            checks.set(check = outcome)
        }
    }
}
