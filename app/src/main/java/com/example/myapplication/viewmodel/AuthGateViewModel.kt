package com.example.myapplication.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.auth.mode.AppMode
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.AppGate
import com.example.feature.auth.usecase.EnsureServerModeUseCase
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

@HiltViewModel
class AuthGateViewModel @Inject constructor(
    observeGate: ObserveAppGateUseCase,
    private val setServerMode: SetServerModeUseCase,
    ensureServerMode: EnsureServerModeUseCase,
) : ViewModel() {

    val state: StateFlow<AppGateState> = observeGate(Unit)
        .filterIsInstance<UseCaseOutputWithStatus.Success<AppGate>>()
        .map { it.result.toState() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppGateState.Splash)

    private var modeChange: Job? = null

    init {
        ensureServerMode(Unit).onEach(::ignore).launchIn(viewModelScope)
    }

    fun onAction(action: AppGateAction) {
        if (modeChange?.isActive == true) return
        val mode = when (action) {
            AppGateAction.OnUseServer -> AppMode.SERVER
            AppGateAction.OnContinueWithoutServer -> AppMode.LOCAL
        }
        modeChange = setServerMode(mode).onEach(::ignore).launchIn(viewModelScope)
    }

    private fun ignore(output: UseCaseOutputWithStatus<*>) {
        when (output) {
            is UseCaseOutputWithStatus.Progress,
            is UseCaseOutputWithStatus.Success,
            is UseCaseOutputWithStatus.Failed -> Unit
        }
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
