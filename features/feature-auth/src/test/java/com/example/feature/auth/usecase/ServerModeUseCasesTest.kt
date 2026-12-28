package com.example.feature.auth.usecase

import com.example.feature.auth.assistant.AuthAssistantSkill
import com.example.feature.auth.model.di.AuthFeatureModule
import com.example.feature.auth.testServerConfig
import com.example.feature.auth.module.network.ServerReachability
import app.cash.turbine.test
import com.example.auth.mode.AppMode
import com.example.auth.model.AuthError
import com.example.auth.model.AuthUser
import com.example.auth.model.SessionState
import com.example.auth.session.AccountActions
import com.example.auth.session.SessionStateProvider
import com.example.domain.EmptyResult
import com.example.domain.Result
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.domain.UnexpectedError
import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.auth.AuthTestGraph
import com.example.feature.auth.FakeServerHealth
import com.example.feature.auth.FakeServerModes
import com.example.feature.auth.R
import com.example.feature.auth.assistant.serverModeFailure
import com.example.feature.auth.api.AuthRequest
import com.example.feature.auth.api.ServerModeChoice
import com.example.feature.auth.grantFor
import com.example.feature.auth.model.domain.AppGate
import com.example.feature.auth.model.domain.ServerCheck
import com.example.feature.auth.model.domain.ServerModeError
import com.example.feature.auth.module.network.ServerCheckTracker
import com.example.feature.auth.module.network.ServerHealthRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerModeUseCasesTest {

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.graph() =
        AuthTestGraph(
            CoroutineScope(
                backgroundScope.coroutineContext + UnconfinedTestDispatcher(
                    testScheduler
                )
            )
        )

    private fun AuthTestGraph.gates() =
        observeGate()(Unit).filterIsInstance<Success<AppGate>>().map { it.result }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the gate asks first, checks the server, then signs in or opens the app`() =
        runTest(UnconfinedTestDispatcher()) {
            val graph = graph()
            graph.gates().test {
                assertEquals(
                    AppGate.ChooseMode(graph.health.serverUrl, isChecking = false),
                    awaitItem()
                )

                graph.setServerMode()(AppMode.SERVER).toList()
                // Checking in between, then sign in: signed out with the server.
                assertEquals(AppGate.SignIn, expectMostRecentItem())
            }
            graph.sessions.onSignedIn(grantFor("sam@example.test"))
            graph.gates().test { assertEquals(AppGate.App(AppMode.SERVER), awaitItem()) }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `an unreachable server leaves the mode unset and offers retry or continue without`() =
        runTest(UnconfinedTestDispatcher()) {
            val graph = graph()
            graph.health.reachable = false

            val output = graph.setServerMode()(AppMode.SERVER).toList().last()

            assertEquals(
                ServerModeError.Unreachable(graph.health.serverUrl),
                (output as Failed).error
            )
            assertEquals(AppMode.UNSET, graph.modes.current())
            graph.gates().test {
                assertEquals(
                    AppGate.ServerUnreachable(graph.health.serverUrl),
                    awaitItem()
                )
            }

            graph.setServerMode()(AppMode.LOCAL).toList()
            graph.gates().test { assertEquals(AppGate.App(AppMode.LOCAL), awaitItem()) }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `switching to no server signs out on this device first`() =
        runTest(UnconfinedTestDispatcher()) {
            val graph = graph()
            graph.modes.setMode(AppMode.SERVER)
            graph.sessions.onSignedIn(grantFor("sam@example.test"))

            graph.setServerMode()(AppMode.LOCAL).toList()

            assertEquals(listOf(false), graph.account.signOuts)
            assertEquals(SessionState.SignedOut, graph.sessions.state.value)
            assertEquals(AppMode.LOCAL, graph.modes.current())
            assertEquals(0, graph.health.checks)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `staging and release save server mode on launch without checking, then sign in`() =
        runTest(UnconfinedTestDispatcher()) {
            val graph = graph().apply { serverOnly = true }
            graph.health.reachable = false // even offline: Sign in opens, and its banner reports the connection
            graph.gates().test {
                assertEquals(AppGate.Loading, awaitItem()) // the splash, never the server question

                graph.ensureServerMode()(Unit).toList()

                assertEquals(AppGate.SignIn, awaitItem())
            }
            assertEquals(AppMode.SERVER, graph.modes.current())
            assertEquals(0, graph.health.checks)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `staging and release move a saved no-server mode to the server`() =
        runTest(UnconfinedTestDispatcher()) {
            val graph = graph().apply { serverOnly = true }
            graph.modes.setMode(AppMode.LOCAL)

            val outputs = graph.ensureServerMode()(Unit).toList()

            assertEquals(AppMode.SERVER, (outputs.last() as Success).result)
            assertEquals(AppMode.SERVER, graph.modes.current())
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `already in server mode, or in debug, there's nothing to save on launch`() =
        runTest(UnconfinedTestDispatcher()) {
            val release = graph().apply { serverOnly = true }
            release.modes.setMode(AppMode.SERVER)
            assertTrue(release.ensureServerMode()(Unit).toList().single() is Progress)

            val debug = graph()
            assertTrue(debug.ensureServerMode()(Unit).toList().single() is Progress)
            assertEquals(AppMode.UNSET, debug.modes.current())
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `staging and release refuse no-server mode and sign nobody out`() =
        runTest(UnconfinedTestDispatcher()) {
            val graph = graph().apply { serverOnly = true }
            graph.modes.setMode(AppMode.SERVER)
            graph.sessions.onSignedIn(grantFor("sam@example.test"))

            val output = graph.setServerMode()(AppMode.LOCAL).toList().last()

            assertEquals(ServerModeError.ServerOnly, (output as Failed).error)
            assertEquals(AppMode.SERVER, graph.modes.current())
            assertTrue(graph.account.signOuts.isEmpty())
        }

    @Test
    fun `the server-mode command is registered in debug only`() {
        val skill = javax.inject.Provider { AuthAssistantSkill() }
        assertEquals(1, AuthFeatureModule.provideAssistantSkills(testServerConfig(), skill).size)
        assertTrue(AuthFeatureModule.provideAssistantSkills(testServerConfig(serverOnly = true), skill).isEmpty())
    }

    private fun AuthTestGraph.handleCommand() = HandleServerModeCommandUseCase(modes, setServerMode())

    private fun command(choice: ServerModeChoice) = AuthRequest.SetServerMode(choice).toCommand()

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the assistant command reports progress, then the switch worded as the answer`() =
        runTest(UnconfinedTestDispatcher()) {
            val graph = graph()
            graph.modes.setMode(AppMode.LOCAL)

            val outputs = graph.handleCommand()(command(ServerModeChoice.SERVER)).toList()

            assertTrue(outputs.first() is Progress)
            val answer = (outputs.single { it !is Progress } as Success).result
            assertEquals(AssistantOutcomeStatus.SUCCESS, answer.status)
            assertEquals(AssistantMessage.Resource(R.string.assistant_server_mode_server), answer.message)
            assertEquals(AppMode.SERVER, graph.modes.current())
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the assistant command to the mode already on changes nothing and says so`() =
        runTest(UnconfinedTestDispatcher()) {
            val graph = graph()
            graph.modes.setMode(AppMode.LOCAL)

            val outputs = graph.handleCommand()(command(ServerModeChoice.LOCAL)).toList()

            val answer = (outputs.last() as Success).result
            assertEquals(AssistantMessage.Resource(R.string.assistant_server_mode_already_local), answer.message)
            assertEquals(0, graph.health.checks)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the assistant command to no server signs out first and answers with the switch`() =
        runTest(UnconfinedTestDispatcher()) {
            val graph = graph()
            graph.modes.setMode(AppMode.SERVER)
            graph.sessions.onSignedIn(grantFor("sam@example.test"))

            val outputs = graph.handleCommand()(command(ServerModeChoice.LOCAL)).toList()

            assertEquals(
                AssistantMessage.Resource(R.string.assistant_server_mode_local),
                (outputs.last() as Success).result.message
            )
            assertEquals(listOf(false), graph.account.signOuts)
            assertEquals(AppMode.LOCAL, graph.modes.current())
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `an unreachable or unverified server fails the command with its error and keeps the mode`() =
        runTest(UnconfinedTestDispatcher()) {
            val graph = graph()
            graph.modes.setMode(AppMode.LOCAL)

            graph.health.reachable = false
            val unreachable = graph.handleCommand()(command(ServerModeChoice.SERVER)).toList().last()
            assertEquals(ServerModeError.Unreachable(graph.health.serverUrl), (unreachable as Failed).error)

            graph.health.insecure = true
            val insecure = graph.handleCommand()(command(ServerModeChoice.SERVER)).toList().last()
            assertEquals(
                ServerModeError.Unreachable(graph.health.serverUrl, insecure = true),
                (insecure as Failed).error
            )
            assertEquals(AppMode.LOCAL, graph.modes.current())
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a command that isn't a server-mode one fails as such`() =
        runTest(UnconfinedTestDispatcher()) {
            val graph = graph()

            val output = graph.handleCommand()(
                AssistantCommand("set_server_mode", null, mapOf("mode" to "sometimes"))
            ).toList().last()

            assertEquals(ServerModeError.NotAServerModeCommand, (output as Failed).error)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `an unexpected failure while switching comes out as Failed, not an exception`() =
        runTest(UnconfinedTestDispatcher()) {
            val modes = FakeServerModes(AppMode.LOCAL)
            val broken = object : ServerHealthRepository {
                override val serverUrl = "http://10.0.2.2:8080/"
                override suspend fun check(): ServerReachability = error("socket exploded")
            }
            val unusedAccount = object : AccountActions {
                override suspend fun signOut(everywhere: Boolean): EmptyResult<AuthError> = error("not used")
                override suspend fun updateDisplayName(displayName: String): Result<AuthUser, AuthError> =
                    error("not used")
            }
            val setMode = SetServerModeUseCase(
                modes, sessionsOf(MutableStateFlow(SessionState.SignedOut)), unusedAccount,
                ServerCheckTracker(), broken, testServerConfig()
            )

            val output = HandleServerModeCommandUseCase(modes, setMode)(command(ServerModeChoice.SERVER)).toList().last()

            assertTrue((output as Failed).error is UnexpectedError)
            assertEquals(AppMode.LOCAL, modes.current())
        }

    @Test
    fun `failed commands are worded for the assistant`() {
        val command = command(ServerModeChoice.SERVER)
        val url = "http://10.0.2.2:8080/"

        assertEquals(
            AssistantOutcomeStatus.INVALID_ARGUMENT,
            command.serverModeFailure(ServerModeError.NotAServerModeCommand).status
        )
        val unreachable = command.serverModeFailure(ServerModeError.Unreachable(url))
        assertEquals(AssistantOutcomeStatus.FAILED, unreachable.status)
        assertEquals(AssistantMessage.Resource(R.string.assistant_server_mode_unreachable, listOf(url)), unreachable.message)
        assertEquals(
            AssistantMessage.Resource(R.string.assistant_server_mode_insecure, listOf(url)),
            command.serverModeFailure(ServerModeError.Unreachable(url, insecure = true)).message
        )
        assertEquals(
            AssistantMessage.Resource(R.string.assistant_server_mode_failed),
            command.serverModeFailure(UnexpectedError("boom")).message
        )
        assertEquals(AssistantOutcomeStatus.FAILED, command.serverModeFailure(ServerModeError.ServerOnly).status)
    }

    @Test
    fun `assistant requests round-trip through commands`() {
        ServerModeChoice.entries.forEach { choice ->
            val request = AuthRequest.SetServerMode(choice)
            assertEquals(request, AuthRequest.from(request.toCommand()))
        }
        assertTrue(AuthRequest.from(AssistantCommand("set_server_mode", null, emptyMap())) == null)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `switching to no server while the session is still loading waits, then signs out`() =
        runTest(UnconfinedTestDispatcher()) {
            // The stored session hasn't been read yet. Deciding now would skip the sign out, and the restore would then
            // bring the account token back while serverless.
            val sessions = MutableStateFlow<SessionState>(SessionState.Loading)
            val signOuts = mutableListOf<Boolean>()
            val account = object : AccountActions {
                override suspend fun signOut(everywhere: Boolean): EmptyResult<AuthError> {
                    signOuts += everywhere
                    sessions.value = SessionState.SignedOut
                    return Result.Success(Unit)
                }

                override suspend fun updateDisplayName(displayName: String): Result<AuthUser, AuthError> =
                    error("not used")
            }
            val modes = FakeServerModes(AppMode.SERVER)
            val setMode = SetServerModeUseCase(
                modes,
                sessionsOf(sessions),
                account,
                ServerCheckTracker(),
                FakeServerHealth(), testServerConfig()
            )

            val run = backgroundScope.launch { setMode(AppMode.LOCAL).toList() }
            assertTrue(signOuts.isEmpty())
            assertEquals(AppMode.SERVER, modes.current())

            sessions.value = SessionState.SignedIn(grantFor("sam@example.test").user)
            run.join()
            assertEquals(listOf(false), signOuts)
            assertEquals(AppMode.LOCAL, modes.current())
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a server that fails the TLS check leaves the mode unset, and says it can't be verified`() =
        runTest(UnconfinedTestDispatcher()) {
            val graph = graph()
            graph.health.insecure = true

            val output = SetServerModeUseCase(
                graph.modes,
                graph.sessions,
                graph.account,
                graph.checks,
                graph.health, testServerConfig()
            )(AppMode.SERVER).toList().last()

            assertEquals(
                ServerModeError.Unreachable(graph.health.serverUrl, insecure = true),
                (output as Failed).error
            )
            assertEquals(AppMode.UNSET, graph.modes.current())
            graph.gates().test {
                assertEquals(
                    AppGate.ServerUnreachable(
                        graph.health.serverUrl,
                        insecure = true
                    ), awaitItem()
                )
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a check cut short by a closed screen doesn't leave the question stuck on checking`() =
        runTest(UnconfinedTestDispatcher()) {
            val graph = graph()
            val answer = CompletableDeferred<ServerReachability>()
            val slowHealth = object : ServerHealthRepository {
                override val serverUrl = graph.health.serverUrl
                override suspend fun check() = answer.await()
            }
            val setMode = SetServerModeUseCase(
                graph.modes,
                graph.sessions,
                graph.account,
                graph.checks,
                slowHealth, testServerConfig()
            )

            val run = backgroundScope.launch { setMode(AppMode.SERVER).toList() }
            assertEquals(ServerCheck.CHECKING, graph.checks.state.value)

            run.cancel() // e.g. the activity finished while the check ran
            assertEquals(ServerCheck.IDLE, graph.checks.state.value)
            graph.gates().test {
                assertEquals(
                    AppGate.ChooseMode(graph.health.serverUrl, isChecking = false),
                    awaitItem()
                )
            }
            assertEquals(AppMode.UNSET, graph.modes.current())
        }

    private fun sessionsOf(flow: MutableStateFlow<SessionState>) = object : SessionStateProvider {
        override val state: StateFlow<SessionState> = flow
    }
}
