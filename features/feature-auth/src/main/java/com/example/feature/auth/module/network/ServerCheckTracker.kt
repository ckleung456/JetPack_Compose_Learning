package com.example.feature.auth.module.network

import com.example.feature.auth.model.domain.ServerCheck
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** The latest server check, in memory only: a new process asks again from the start. */
@Singleton
class ServerCheckTracker @Inject constructor() {
    private val _state = MutableStateFlow(ServerCheck.IDLE)
    val state: StateFlow<ServerCheck> = _state.asStateFlow()

    fun set(check: ServerCheck) {
        _state.update {
            check
        }
    }
}
