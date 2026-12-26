package com.example.feature.auth.usecase

import com.example.auth.mode.AppMode
import com.example.auth.mode.ServerModeRepository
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

/**
 * Changes the mode, from the first-launch question, Settings or the assistant.
 * - To [AppMode.SERVER]: only if the server answers; otherwise fails with [ServerModeError.Unreachable] and nothing
 *   changes. The app then asks the user to sign in.
 * - To [AppMode.LOCAL]: signs out first (this device), so no account token is left to be sent while serverless.
 *
 * Emits only the mode that is now saved. What the app shows next is not decided here: [ObserveAppGateUseCase] and
 * [ObserveServerSettingsUseCase] follow the mode, the session and the check, which also change without this use case
 * (sign in, a session ending, another caller). Returning a screen from here would be a snapshot that goes stale.
 */
class SetServerModeUseCase @Inject constructor(
    private val modes: ServerModeRepository,
    private val sessions: SessionStateProvider,
    private val account: AccountActions,
    private val checks: ServerCheckTracker,
    private val health: ServerHealthRepository,
) : FlowUseCase<AppMode, AppMode, AppMode>() {

    override fun isValidInput(input: AppMode) = input != AppMode.UNSET

    override suspend fun flowWork(input: AppMode): Flow<AppMode> = flow {
        when (input) {
            AppMode.SERVER -> checkServer()
            AppMode.LOCAL -> {
                checks.set(ServerCheck.IDLE)
                // Wait for the stored session to be read: a session still loading would otherwise be skipped here and
                // then restored as signed in, leaving an account token behind while serverless.
                val session = sessions.state.first { it !is SessionState.Loading }
                if (session is SessionState.SignedIn) account.signOut(everywhere = false)
            }

            AppMode.UNSET -> Unit
        }
        modes.setMode(mode = input)
        emit(input)
    }

    /**
     * Reports the check through [ServerCheckTracker], which the gate shows ("checking", "can't reach"). The tracker is
     * a singleton, so it is always reset when the check ends, also when the caller is cancelled (its screen closed) or
     * the check throws; otherwise a later screen would show "checking" with its buttons disabled for good.
     */
    private suspend fun checkServer() {
        checks.set(check = ServerCheck.CHECKING)
        var outcome = ServerCheck.IDLE
        try {
            if (!health.isReachable()) {
                outcome = ServerCheck.UNREACHABLE
                throw ErrorExcept(ServerModeError.Unreachable(health.serverUrl))
            }
        } finally {
            checks.set(check = outcome)
        }
    }

    override suspend fun onSucceedDataHandling(intermediate: AppMode) =
        UseCaseOutputWithStatus.Success(intermediate)
}
