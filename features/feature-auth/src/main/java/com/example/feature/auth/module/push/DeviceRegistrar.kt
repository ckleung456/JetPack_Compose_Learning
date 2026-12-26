package com.example.feature.auth.module.push

import android.content.Context
import android.util.Log
import com.example.auth.data.AccountRemoteRepository
import com.example.auth.data.DeviceIdRepository
import com.example.auth.di.AuthScope
import com.example.auth.mode.AppMode
import com.example.auth.mode.AppModeProvider
import com.example.auth.model.AuthError
import com.example.auth.model.PushChannel
import com.example.auth.model.SessionState
import com.example.auth.session.SessionManager
import com.example.domain.Result
import com.example.push.PushToken
import com.example.push.PushTokenRepository
import com.example.push.PushType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds

/**
 * Tells the server where to push for this install (`PUT /v1/devices/{deviceId}`), whenever someone is signed in and
 * the vendor token (FCM / HMS / JPush, from [PushTokenRepository]) is known: after sign-in, after the token changes,
 * and on every app start (cheap, and heals a registration the server lost). Network failures are retried with backoff.
 * Signing out removes the device on the server as part of `POST /v1/auth/logout`.
 */
@Singleton
class DeviceRegistrar @Inject constructor(
    private val sessions: SessionManager,
    private val modes: AppModeProvider,
    private val pushTokens: PushTokenRepository,
    private val account: AccountRemoteRepository,
    private val deviceIds: DeviceIdRepository,
    @ApplicationContext private val context: Context,
    @AuthScope private val scope: CoroutineScope,
) {
    companion object {
        private const val TAG = "DeviceRegistrar"
        private const val BASE_BACKOFF_MS = 2_000L
        private const val MAX_BACKOFF_MS = 120_000L
    }

    private val started = AtomicBoolean(false)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            val userId = sessions.state.map { (it as? SessionState.SignedIn)?.user?.id }
                .distinctUntilChanged()
            // Without the server, chat registers the token on its socket instead.
            combine(
                userId,
                modes.mode,
                pushTokens.token
            ) { user, mode, token -> token.takeIf { user != null && mode == AppMode.SERVER } }
                .distinctUntilChanged()
                .collectLatest { token -> if (token != null) registerWithRetry(token) }
        }
    }

    private suspend fun registerWithRetry(token: PushToken) {
        var attempt = 0
        while (true) {
            val result = account.registerDevice(
                deviceIds.deviceId(),
                token.type.toChannel(),
                token.token,
                appVersion()
            )
            if (result is Result.Success) return
            val error = (result as Result.Error).error
            // Only a lost connection is worth retrying; anything else (signed out, rejected) won't fix itself.
            if (error != AuthError.Network) {
                Log.w(TAG, "Device registration failed: $error")
                return
            }
            delay(min(MAX_BACKOFF_MS, BASE_BACKOFF_MS shl min(attempt++, 6)).milliseconds)
        }
    }

    private fun appVersion(): String =
        runCatching {
            context.packageManager.getPackageInfo(
                context.packageName,
                0
            ).versionName
        }.getOrNull() ?: "unknown"

    private fun PushType.toChannel() = when (this) {
        PushType.FCM -> PushChannel.FCM
        PushType.HMS -> PushChannel.HMS
        PushType.JPUSH -> PushChannel.JPUSH
    }
}
