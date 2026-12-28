package com.example.myapplication.viewmodel

import com.example.feature.auth.module.network.ServerReachability
import com.example.auth.mode.AppMode
import com.example.auth.mode.ServerModeRepository
import com.example.auth.model.AuthError
import com.example.auth.model.AuthUser
import com.example.auth.model.SessionState
import com.example.auth.session.AccountActions
import com.example.auth.session.SessionStateProvider
import com.example.domain.EmptyResult
import com.example.domain.Result
import com.example.feature.auth.module.network.ServerCheckTracker
import com.example.feature.auth.module.network.ServerHealthRepository
import com.example.auth.server.ServerConfig
import com.example.feature.auth.usecase.EnsureServerModeUseCase
import com.example.feature.auth.usecase.ObserveAppGateUseCase
import com.example.feature.auth.usecase.SetServerModeUseCase
import com.example.myapplication.model.domain.AppGateAction
import com.example.myapplication.model.domain.AppGateState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * The gate follows the mode, the session and the server check, whoever changes them, instead of a snapshot taken
 * when one of its own buttons was pressed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AuthGateViewModelTest {

    private val serverUrl = "http://10.0.2.2:8080/"
    private val user = AuthUser(id = "u1", email = "sam@example.test", displayName = "Sam")

    private val modes = FakeModes()
    private val sessions = MutableStateFlow<SessionState>(SessionState.SignedOut)
    private val health = FakeHealth()
    private val checks = ServerCheckTracker()
    private val signOuts = mutableListOf<Boolean>()

    private val sessionProvider = object : SessionStateProvider {
        override val state: StateFlow<SessionState> = sessions
    }
    private val account = object : AccountActions {
        override suspend fun signOut(everywhere: Boolean): EmptyResult<AuthError> {
            signOuts += everywhere
            sessions.value = SessionState.SignedOut
            return Result.Success(Unit)
        }

        override suspend fun updateDisplayName(displayName: String): Result<AuthUser, AuthError> = error("not used")
    }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** [serverOnly]: staging or release, which always use the server. */
    private fun viewModel(serverOnly: Boolean = false): AuthGateViewModel {
        val config = ServerConfig(serverUrl, "ws://10.0.2.2:8080/ws", pins = emptyList(), serverOnly = serverOnly)
        return AuthGateViewModel(
            observeGate = ObserveAppGateUseCase(modes, sessionProvider, checks, health, config),
            setServerMode = SetServerModeUseCase(modes, sessionProvider, account, checks, health, config),
            ensureServerMode = EnsureServerModeUseCase(config, modes),
        )
    }

    private fun ask(isChecking: Boolean = false, isUnreachable: Boolean = false) =
        AppGateState.AskServerMode(serverUrl, isChecking, isUnreachable)

    @Test
    fun `a fresh install asks the server question instead of staying on the splash`() = runTest {
        assertEquals(ask(), viewModel().state.value)
    }

    @Test
    fun `a saved answer opens straight to where it leads, also after process death`() = runTest {
        modes.state.value = AppMode.LOCAL
        assertEquals(AppGateState.App, viewModel().state.value)

        modes.state.value = AppMode.SERVER
        sessions.value = SessionState.SignedIn(user)
        assertEquals(AppGateState.App, viewModel().state.value)
    }

    @Test
    fun `yes shows checking, then sign in, then the app once signed in on the login screen`() = runTest {
        val answer = CompletableDeferred<Boolean>()
        health.answer = answer
        val vm = viewModel()

        vm.onAction(AppGateAction.OnUseServer)
        assertEquals(ask(isChecking = true), vm.state.value)

        answer.complete(true)
        assertEquals(AppGateState.SignIn, vm.state.value)

        // Signing in happens in another ViewModel; the gate follows the session.
        sessions.value = SessionState.SignedIn(user)
        assertEquals(AppGateState.App, vm.state.value)
    }

    @Test
    fun `an unreachable server offers retry or continue without`() = runTest {
        health.reachable = false
        val vm = viewModel()

        vm.onAction(AppGateAction.OnUseServer)
        assertEquals(ask(isUnreachable = true), vm.state.value)
        assertEquals(AppMode.UNSET, modes.state.value)

        vm.onAction(AppGateAction.OnContinueWithoutServer)
        assertEquals(AppGateState.App, vm.state.value)
    }

    @Test
    fun `a server that can't be verified says so, with retry or continue without`() = runTest {
        health.insecure = true
        val vm = viewModel()

        vm.onAction(AppGateAction.OnUseServer)

        assertEquals(AppGateState.AskServerMode(serverUrl, isChecking = false, isUnreachable = true, isInsecure = true), vm.state.value)
        assertEquals(AppMode.UNSET, modes.state.value)
    }

    @Test
    fun `retry after starting the server signs in`() = runTest {
        health.reachable = false
        val vm = viewModel()
        vm.onAction(AppGateAction.OnUseServer)

        health.reachable = true
        vm.onAction(AppGateAction.OnUseServer)
        assertEquals(AppGateState.SignIn, vm.state.value)
    }

    @Test
    fun `follows changes made elsewhere - settings, the assistant, a session ending`() = runTest {
        modes.state.value = AppMode.SERVER
        sessions.value = SessionState.SignedIn(user)
        val vm = viewModel()
        assertEquals(AppGateState.App, vm.state.value)

        // The session ended on the server (signed out everywhere, refresh refused).
        sessions.value = SessionState.SignedOut
        assertEquals(AppGateState.SignIn, vm.state.value)

        // Settings or the assistant switched to no server.
        modes.state.value = AppMode.LOCAL
        assertEquals(AppGateState.App, vm.state.value)
    }

    @Test
    fun `a session still loading shows the splash, then whatever it turns out to be`() = runTest {
        modes.state.value = AppMode.SERVER
        sessions.value = SessionState.Loading
        val vm = viewModel()
        assertEquals(AppGateState.Splash, vm.state.value)

        sessions.value = SessionState.SignedOut
        assertEquals(AppGateState.SignIn, vm.state.value)
    }

    @Test
    fun `a second tap while the check runs is ignored`() = runTest {
        val answer = CompletableDeferred<Boolean>()
        health.answer = answer
        val vm = viewModel()

        vm.onAction(AppGateAction.OnUseServer)
        vm.onAction(AppGateAction.OnUseServer)
        vm.onAction(AppGateAction.OnContinueWithoutServer)
        answer.complete(true)

        assertEquals(1, health.checks)
        assertEquals(AppMode.SERVER, modes.state.value)
        assertEquals(emptyList<Boolean>(), signOuts)
    }

    @Test
    fun `staging and release open sign in without asking or checking, also offline`() = runTest {
        health.reachable = false

        val vm = viewModel(serverOnly = true)

        assertEquals(AppGateState.SignIn, vm.state.value)
        assertEquals(AppMode.SERVER, modes.state.value)
        assertEquals(0, health.checks)
    }

    @Test
    fun `staging and release open the app when signed in, with no check`() = runTest {
        modes.state.value = AppMode.SERVER
        sessions.value = SessionState.SignedIn(user)

        assertEquals(AppGateState.App, viewModel(serverOnly = true).state.value)
        assertEquals(0, health.checks)
    }

    @Test
    fun `staging and release ignore a request for no-server mode`() = runTest {
        val vm = viewModel(serverOnly = true)

        vm.onAction(AppGateAction.OnContinueWithoutServer)

        assertEquals(AppMode.SERVER, modes.state.value)
        assertEquals(AppGateState.SignIn, vm.state.value)
    }

    private class FakeModes : ServerModeRepository {
        val state = MutableStateFlow(AppMode.UNSET)
        override val mode: Flow<AppMode> = state
        override suspend fun current() = state.value
        override suspend fun setMode(mode: AppMode) {
            state.value = mode
        }
    }

    private inner class FakeHealth : ServerHealthRepository {
        override val serverUrl = this@AuthGateViewModelTest.serverUrl
        var reachable = true
        var insecure = false
        var answer: CompletableDeferred<Boolean>? = null
        var checks = 0
        override suspend fun check(): ServerReachability {
            checks++
            val reached = answer?.await() ?: reachable
            return when {
                insecure -> ServerReachability.INSECURE
                reached -> ServerReachability.REACHABLE
                else -> ServerReachability.UNREACHABLE
            }
        }
    }
}
