package com.example.myapplication.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.auth.mode.AppMode
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.AppGate
import com.example.feature.auth.usecase.ObserveAppGateUseCase
import com.example.feature.auth.usecase.SetServerModeUseCase
import com.example.myapplication.model.domain.AppGateAction
import com.example.myapplication.model.domain.AppGateState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * What the app shows in front of everything: splash, the server question, sign in, or the app.
 *
 * The state has one writer: [ObserveAppGateUseCase], which follows the mode, the session and the server check. So it
 * also follows changes that don't start here: signing in on the Login screen, signing out or switching mode in
 * Settings or through the assistant, a session ending on the server, and process restarts.
 *
 * Actions only start [SetServerModeUseCase]. Its result is not copied into the state: the mode it saves, and the
 * "checking" / "can't reach" it reports, come back through the gate.
 */
@HiltViewModel
class AuthGateViewModel @Inject constructor(
    observeGate: ObserveAppGateUseCase,
    private val setServerMode: SetServerModeUseCase,
) : ViewModel() {

    val state: StateFlow<AppGateState> = observeGate(Unit)
        .filterIsInstance<UseCaseOutputWithStatus.Success<AppGate>>()
        .map { it.result.toState() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppGateState.Splash)

    /** The running mode change. A second tap while one runs is ignored, so two checks or sign-outs can't overlap. */
    private var modeChange: Job? = null

    fun onAction(action: AppGateAction) {
        if (modeChange?.isActive == true) return
        val mode = when (action) {
            AppGateAction.OnUseServer -> AppMode.SERVER
            AppGateAction.OnContinueWithoutServer -> AppMode.LOCAL
        }
        modeChange = setServerMode(mode)
            .onEach { output ->
                when (output) {
                    // The gate itself follows the check ("checking", "can't reach") and the saved mode through
                    // observeGate, so a step here has nothing more to show.
                    is UseCaseOutputWithStatus.Progress,
                    is UseCaseOutputWithStatus.Success,
                    is UseCaseOutputWithStatus.Failed -> Unit
                }
            }
            .launchIn(viewModelScope)
    }

    private fun AppGate.toState(): AppGateState = when (this) {
        AppGate.Loading -> AppGateState.Splash
        is AppGate.ChooseMode -> AppGateState.AskServerMode(serverUrl, isChecking, isUnreachable = false)
        is AppGate.ServerUnreachable ->
            AppGateState.AskServerMode(serverUrl, isChecking = false, isUnreachable = true, isInsecure = insecure)
        AppGate.SignIn -> AppGateState.SignIn
        is AppGate.App -> AppGateState.App
    }
}
