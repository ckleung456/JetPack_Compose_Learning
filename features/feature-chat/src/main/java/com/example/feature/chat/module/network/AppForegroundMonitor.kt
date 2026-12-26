package com.example.feature.chat.module.network

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** Whether any of the app's activities is visible. */
interface AppForegroundMonitor {
    val isForeground: Flow<Boolean>
}

class ProcessForegroundMonitor @Inject constructor() : AppForegroundMonitor {
    override val isForeground: Flow<Boolean> =
        ProcessLifecycleOwner.get().lifecycle.currentStateFlow
            .map { it.isAtLeast(Lifecycle.State.STARTED) }
            .distinctUntilChanged()
}
