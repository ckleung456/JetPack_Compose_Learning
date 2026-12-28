package com.example.feature.auth.usecase

import com.example.auth.mode.AppMode
import com.example.auth.mode.ServerModeRepository
import com.example.auth.server.ServerConfig
import com.example.auth.model.SessionState
import com.example.auth.session.SessionStateProvider
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.AppGate
import com.example.feature.auth.model.domain.ServerCheck
import com.example.feature.auth.module.network.ServerCheckTracker
import com.example.feature.auth.module.network.ServerHealthRepository
import com.example.shared.lib.FlowUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject

/**
 * What the app shows: the server question, the sign-in flow or the app. Every rule of the gate lives here:
 * - staging and release ([ServerConfig.serverOnly]) never ask: the splash until [EnsureServerModeUseCase] has saved
 *   server mode, then the server rules below;
 * - mode not chosen → ask (with the check's progress or failure);
 * - no server → the app, without sign in;
 * - server → splash while the stored session loads, sign in when signed out, the app when signed in.
 */
class ObserveAppGateUseCase @Inject constructor(
    private val modes: ServerModeRepository,
    private val sessions: SessionStateProvider,
    private val checks: ServerCheckTracker,
    private val health: ServerHealthRepository,
    private val config: ServerConfig,
) : FlowUseCase<Unit, AppGate, AppGate>() {

    override suspend fun flowWork(input: Unit): Flow<AppGate> =
        combine(modes.mode, sessions.state, checks.state) { mode, session, check ->
            gate(
                mode = mode,
                session = session,
                check = check
            )
        }
            .distinctUntilChanged()

    private fun gate(mode: AppMode, session: SessionState, check: ServerCheck): AppGate =
        if (config.serverOnly && mode != AppMode.SERVER) AppGate.Loading else when (mode) {
            AppMode.UNSET -> when (check) {
                ServerCheck.UNREACHABLE -> AppGate.ServerUnreachable(serverUrl = health.serverUrl)
                ServerCheck.INSECURE -> AppGate.ServerUnreachable(
                    serverUrl = health.serverUrl,
                    insecure = true
                )

                else -> AppGate.ChooseMode(
                    serverUrl = health.serverUrl,
                    isChecking = check == ServerCheck.CHECKING
                )
            }

            AppMode.LOCAL -> AppGate.App(mode = AppMode.LOCAL)
            AppMode.SERVER -> when (session) {
                SessionState.Loading -> AppGate.Loading
                SessionState.SignedOut -> AppGate.SignIn
                is SessionState.SignedIn -> AppGate.App(mode = AppMode.SERVER)
            }
        }

    override suspend fun onSucceedDataHandling(intermediate: AppGate) =
        UseCaseOutputWithStatus.Success(intermediate)
}
