package com.example.feature.auth.usecase

import com.example.auth.biometric.BiometricCredentialStore
import com.example.auth.mode.AppMode
import com.example.auth.mode.ServerModeRepository
import com.example.auth.server.ServerConfig
import com.example.auth.model.SessionState
import com.example.auth.session.SessionStateProvider
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.BiometricSetting
import com.example.feature.auth.model.domain.ServerSettings
import com.example.feature.auth.module.network.ServerHealthRepository
import com.example.shared.lib.FlowUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject

/** The server & account section: mode, server address, who is signed in, and fingerprint sign-in. */
class ObserveServerSettingsUseCase @Inject constructor(
    private val modes: ServerModeRepository,
    private val sessions: SessionStateProvider,
    private val biometrics: BiometricCredentialStore,
    private val health: ServerHealthRepository,
    private val config: ServerConfig,
) : FlowUseCase<Unit, ServerSettings, ServerSettings>() {

    override suspend fun flowWork(input: Unit): Flow<ServerSettings> = combine(
        modes.mode,
        sessions.state,
        biometrics.enrolledEmail,
        biometrics.declined,
    ) { mode, session, enrolledEmail, declined ->
        val email = (session as? SessionState.SignedIn)?.user?.email
        val biometric = when {
            mode != AppMode.SERVER || email == null || !biometrics.isDeviceCapable() -> BiometricSetting.UNAVAILABLE
            enrolledEmail == email -> BiometricSetting.ON
            declined -> BiometricSetting.OFF
            else -> BiometricSetting.PENDING
        }
        ServerSettings(
            mode = mode,
            serverUrl = health.serverUrl,
            email = email,
            biometric = biometric,
            showServerOption = !config.serverOnly,
        )
    }.distinctUntilChanged()

    override suspend fun onSucceedDataHandling(intermediate: ServerSettings) =
        UseCaseOutputWithStatus.Success(intermediate)
}
