package com.example.feature.auth

import com.example.feature.auth.module.network.ServerReachability
import com.example.auth.server.ServerConfig
import com.example.feature.auth.ui.common.ServerConnectionWatcher
import com.example.feature.auth.usecase.EnsureServerModeUseCase
import com.example.feature.auth.usecase.ObserveServerConnectionUseCase
import com.example.network.connectivity.NetworkMonitor
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.example.auth.biometric.BiometricChallenge
import com.example.auth.biometric.BiometricCredentialStore
import com.example.auth.biometric.BiometricCredentials
import com.example.auth.biometric.BiometricError
import com.example.auth.data.AccountRemoteRepository
import com.example.auth.data.AuthRemoteRepository
import com.example.auth.model.PushChannel
import com.example.auth.session.AccountService
import com.example.feature.auth.usecase.ChangePasswordUseCase
import com.example.feature.auth.usecase.DeleteAccountUseCase
import com.example.feature.auth.usecase.SaveBiometricPasswordUseCase
import com.example.auth.data.DeviceIdRepository
import com.example.auth.data.SessionLocalRepository
import com.example.auth.data.StoredSession
import com.example.auth.mode.AppMode
import com.example.auth.mode.ServerModeRepository
import com.example.auth.model.AuthError
import com.example.auth.model.AuthGrant
import com.example.auth.model.AuthUser
import com.example.auth.session.AccountActions
import com.example.auth.session.AuthClock
import com.example.auth.session.SessionManager
import com.example.auth.session.SignOutHook
import com.example.domain.EmptyResult
import com.example.domain.Result
import com.example.feature.auth.module.network.ServerCheckTracker
import com.example.feature.auth.module.network.ServerHealthRepository
import com.example.feature.auth.ui.common.BiometricEnrollmentFlow
import com.example.feature.auth.usecase.BiometricOfferRule
import com.example.feature.auth.usecase.BiometricSignInUseCase
import com.example.feature.auth.usecase.CompleteSignInUseCase
import com.example.feature.auth.usecase.LoginUseCase
import com.example.feature.auth.usecase.ObserveAppGateUseCase
import com.example.feature.auth.usecase.ObserveBiometricSignInUseCase
import com.example.feature.auth.usecase.PrepareBiometricEnrollmentUseCase
import com.example.feature.auth.usecase.PrepareBiometricSignInUseCase
import com.example.feature.auth.usecase.RegisterUseCase
import com.example.feature.auth.usecase.SetServerModeUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import javax.crypto.Cipher
import javax.inject.Provider

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    private val dispatcher: TestDispatcher = UnconfinedTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

class FakePreferencesDataStore : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    override val data: Flow<Preferences> = state
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(state.value).also { state.value = it }
}

class InMemorySessionLocal : SessionLocalRepository {
    var session: StoredSession? = null
    override suspend fun read() = session
    override suspend fun write(session: StoredSession) {
        this.session = session
    }

    override suspend fun clear() {
        session = null
    }
}

fun grantFor(email: String, displayName: String = "Sam") = AuthGrant(
    user = AuthUser(id = "u1", email = email, displayName = displayName),
    accessToken = "access",
    accessExpiresAt = Long.MAX_VALUE / 2,
    refreshToken = "refresh",
    refreshExpiresAt = Long.MAX_VALUE / 2,
    yelpApiKey = null,
)

/** Records calls; answers with [result] or a grant for the given email. */
class FakeAuthRemote : AuthRemoteRepository {
    val calls = mutableListOf<String>()
    var error: AuthError? = null

    /** The Idempotency-Key of each register call, in order. */
    val registerKeys = mutableListOf<String?>()

    override suspend fun register(
        email: String,
        password: String,
        displayName: String,
        deviceId: String,
        idempotencyKey: String?,
    ): Result<AuthGrant, AuthError> {
        calls += "register:$email:$displayName:$deviceId"
        registerKeys += idempotencyKey
        return error?.let { Result.Error(it) } ?: Result.Success(grantFor(email, displayName))
    }

    override suspend fun login(
        email: String,
        password: String,
        deviceId: String
    ): Result<AuthGrant, AuthError> {
        calls += "login:$email:$deviceId"
        return error?.let { Result.Error(it) } ?: Result.Success(grantFor(email))
    }

    override suspend fun refresh(refreshToken: String): Result<AuthGrant, AuthError> =
        Result.Error(AuthError.SessionExpired)
}

/** Fingerprint sign-in without the Keystore: "encrypts" in memory; [capable], [invalidated] simulate the device. */
class FakeBiometricStore : BiometricCredentialStore {
    var capable = true
    var invalidated = false
    private val saved = MutableStateFlow<BiometricCredentials?>(null)
    private val _declined = MutableStateFlow(false)
    val savedCredentials get() = saved.value

    override val enrolledEmail: Flow<String?> = saved.map { it?.email }
    override val declined: Flow<Boolean> = _declined

    override fun isDeviceCapable() = capable

    override fun prepareEncrypt(): Result<BiometricChallenge, BiometricError> =
        if (capable) Result.Success(challenge(true)) else Result.Error(BiometricError.Unavailable)

    override suspend fun prepareDecrypt(): Result<BiometricChallenge, BiometricError> = when {
        invalidated -> {
            clear()
            Result.Error(BiometricError.Invalidated)
        }

        saved.value == null -> Result.Error(BiometricError.NotEnrolled)
        else -> Result.Success(challenge(false))
    }

    override suspend fun save(
        challenge: BiometricChallenge,
        email: String,
        password: String
    ): EmptyResult<BiometricError> {
        saved.value = BiometricCredentials(email, password)
        _declined.value = false
        return Result.Success(Unit)
    }

    override suspend fun read(challenge: BiometricChallenge): Result<BiometricCredentials, BiometricError> =
        saved.value?.let { Result.Success(it) } ?: Result.Error(BiometricError.NotEnrolled)

    override suspend fun setDeclined(declined: Boolean) {
        _declined.value = declined
    }

    override suspend fun clear() {
        saved.value = null
    }

    private fun challenge(encrypt: Boolean) =
        BiometricChallenge(Cipher.getInstance("AES/GCM/NoPadding"), encrypt)
}

class FakeServerModes(initial: AppMode = AppMode.UNSET) : ServerModeRepository {
    val state = MutableStateFlow(initial)
    override val mode: Flow<AppMode> = state
    override suspend fun current() = state.value
    override suspend fun setMode(mode: AppMode) {
        state.value = mode
    }
}

class FakeServerHealth(var reachable: Boolean = true) : ServerHealthRepository {
    override val serverUrl = "http://10.0.2.2:8080/"
    var checks = 0

    /** It answers, but fails the pinning or certificate check. */
    var insecure = false

    /** Set to hold a check until completed. */
    var gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    /** Set to make the check throw (a bug, not a connection problem). */
    var failure: Throwable? = null
    override suspend fun check(): ServerReachability {
        checks++
        gate?.await()
        failure?.let { throw it }
        return when {
            insecure -> ServerReachability.INSECURE
            reachable -> ServerReachability.REACHABLE
            else -> ServerReachability.UNREACHABLE
        }
    }
}

/** The server's account routes: one account whose password is [password]; [error] fails every call. */
class FakeAccountRemote : AccountRemoteRepository {
    var password = "old password"
    var error: AuthError? = null
    var deleted = false
    val calls = mutableListOf<String>()

    override suspend fun logout(deviceId: String): EmptyResult<AuthError> = Result.Success(Unit)
    override suspend fun logoutAll(): EmptyResult<AuthError> = Result.Success(Unit)
    override suspend fun updateDisplayName(displayName: String): Result<AuthUser, AuthError> = error("not used")
    override suspend fun registerDevice(deviceId: String, channel: PushChannel, token: String, appVersion: String) =
        Result.Success(Unit)

    override suspend fun changePassword(
        currentPassword: String,
        newPassword: String,
        deviceId: String,
    ): Result<AuthGrant, AuthError> {
        calls += "password:$deviceId"
        error?.let { return Result.Error(it) }
        if (currentPassword != password) return Result.Error(AuthError.WrongPassword)
        password = newPassword
        return Result.Success(grantFor("sam@example.test").copy(accessToken = "access-2", refreshToken = "refresh-2"))
    }

    override suspend fun deleteAccount(password: String): EmptyResult<AuthError> {
        calls += "delete"
        error?.let { return Result.Error(it) }
        if (password != this.password) return Result.Error(AuthError.WrongPassword)
        deleted = true
        return Result.Success(Unit)
    }
}

/** Records sign-outs; signing out ends the [sessions] session like the real AccountService. */
class FakeAccountActions(private val sessions: SessionManager) : AccountActions {
    val signOuts = mutableListOf<Boolean>()
    override suspend fun signOut(everywhere: Boolean): EmptyResult<AuthError> {
        signOuts += everywhere
        sessions.signOutLocally()
        return Result.Success(Unit)
    }

    override suspend fun updateDisplayName(displayName: String): Result<AuthUser, AuthError> =
        error("not used")
}

class AuthTestGraph(scope: CoroutineScope) {
    val remote = FakeAuthRemote()
    val local = InMemorySessionLocal()
    val deviceIds = DeviceIdRepository(FakePreferencesDataStore(), FakePreferencesDataStore())
    val sessions = SessionManager(
        local = local,
        remote = remote,
        signOutHooks = Provider { emptySet<SignOutHook>() },
        clock = AuthClock { 0L },
        scope = scope,
    )
    val biometrics = FakeBiometricStore()
    val modes = FakeServerModes()
    val health = FakeServerHealth()
    val account = FakeAccountActions(sessions)
    val checks = ServerCheckTracker()
    val accountRemote = FakeAccountRemote()
    val accountService = AccountService(sessions, accountRemote, deviceIds, biometrics)

    /** Signed in as sam@example.test, as after a password sign in. */
    suspend fun signIn() = sessions.onSignedIn(grantFor("sam@example.test"))
    fun changePassword() = ChangePasswordUseCase(accountService, biometrics)
    fun deleteAccount() = DeleteAccountUseCase(accountService)
    fun saveBiometricPassword() = SaveBiometricPasswordUseCase(sessions, biometrics)

    val offerRule get() = BiometricOfferRule(biometrics)
    fun login() = LoginUseCase(remote, deviceIds, offerRule)
    fun register() = RegisterUseCase(remote, deviceIds, offerRule)
    fun completeSignIn() = CompleteSignInUseCase(sessions, biometrics)
    fun enrollmentFlow() =
        BiometricEnrollmentFlow(PrepareBiometricEnrollmentUseCase(biometrics), completeSignIn())

    fun observeBiometric() = ObserveBiometricSignInUseCase(biometrics)
    fun prepareBiometricSignIn() = PrepareBiometricSignInUseCase(biometrics)
    fun biometricSignIn() = BiometricSignInUseCase(biometrics, remote, deviceIds, sessions)
    val network = FakeNetworkMonitor()

    /** Set to act like staging or release: server only, no server question. */
    var serverOnly = false
    val config get() = testServerConfig(serverOnly)
    fun setServerMode() = SetServerModeUseCase(modes, sessions, account, checks, health, config)
    fun observeGate() = ObserveAppGateUseCase(modes, sessions, checks, health, config)
    fun ensureServerMode() = EnsureServerModeUseCase(config, modes)
    fun observeServerConnection() = ObserveServerConnectionUseCase(health, network)
    fun connectionWatcher() = ServerConnectionWatcher(observeServerConnection())
}

/** The device's network, switched by the test. */
class FakeNetworkMonitor(online: Boolean = true) : NetworkMonitor {
    val state = MutableStateFlow(online)
    override val isOnline: Flow<Boolean> = state
}

/** Debug's server, or a staging / release one with [serverOnly]. */
fun testServerConfig(serverOnly: Boolean = false) = ServerConfig(
    apiBaseUrl = "http://10.0.2.2:8080/",
    webSocketUrl = "ws://10.0.2.2:8080/ws",
    pins = emptyList(),
    serverOnly = serverOnly,
)
