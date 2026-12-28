package com.example.feature.auth.usecase

import com.example.auth.mode.AppMode
import com.example.auth.mode.ServerModeRepository
import com.example.auth.server.ServerConfig
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.shared.lib.FlowUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

class EnsureServerModeUseCase @Inject constructor(
    private val config: ServerConfig,
    private val modes: ServerModeRepository,
) : FlowUseCase<Unit, AppMode, AppMode>() {

    override suspend fun flowWork(input: Unit): Flow<AppMode> = flow {
        if (config.serverOnly && modes.current() != AppMode.SERVER) {
            modes.setMode(mode = AppMode.SERVER)
            emit(AppMode.SERVER)
        }
    }

    override suspend fun onSucceedDataHandling(intermediate: AppMode) =
        UseCaseOutputWithStatus.Success(intermediate)
}
