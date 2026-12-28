package com.example.feature.auth.usecase

import com.example.feature.auth.testServerConfig
import com.example.auth.biometric.BiometricChallenge
import com.example.auth.mode.AppMode
import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.feature.auth.api.AuthRequest
import com.example.feature.auth.api.ServerModeChoice
import com.example.feature.auth.module.network.ServerHealthRepository
import com.example.feature.auth.module.network.ServerReachability
import kotlinx.coroutines.CompletableDeferred
import com.example.auth.model.AuthError
import com.example.auth.model.AuthField
import com.example.auth.model.SessionState
import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.auth.AuthTestGraph
import com.example.feature.auth.MainDispatcherRule
import com.example.feature.auth.R
import com.example.feature.auth.model.domain.ChangePassword
import com.example.feature.auth.model.domain.ServerSettingsAction
import com.example.feature.auth.model.domain.ServerSettingsDialog
import com.example.feature.auth.model.domain.ServerSettingsEvent
import com.example.feature.auth.ui.settings.ServerSettingsViewModel
import com.example.presentation.biometric.BiometricPromptResult
import com.example.presentation.model.UiText
import com.example.shared.lib.assistant.AssistantCommandBus
import com.example.shared.lib.assistant.ObserveAssistantCommandsUseCase
import com.example.shared.lib.assistant.ReportAssistantOutcomeUseCase
import app.cash.turbine.test
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import javax.crypto.Cipher

class AccountSecurityTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    // Change password

    @Test
    fun `changing the password keeps this device signed in with the new tokens`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.signIn()

        val output = graph.changePassword()(ChangePassword.Input("old password", "new password 1")).toList().last()

        assertEquals(Success(ChangePassword.Output(reEnrollBiometric = false)), output)
        assertEquals("new password 1", graph.accountRemote.password)
        assertEquals("refresh-2", graph.local.session?.refreshToken)
        assertTrue(graph.sessions.state.value is SessionState.SignedIn)
        assertEquals("password:${graph.deviceIds.deviceId()}", graph.accountRemote.calls.single())
    }

    @Test
    fun `with fingerprint sign-in on, the old saved password is deleted and a re-enrollment is asked for`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.signIn()
        graph.biometrics.save(BiometricChallenge(Cipher.getInstance("AES/GCM/NoPadding"), true), "sam@example.test", "old password")

        val output = graph.changePassword()(ChangePassword.Input("old password", "new password 1")).toList().last()

        assertEquals(Success(ChangePassword.Output(reEnrollBiometric = true)), output)
        assertNull(graph.biometrics.savedCredentials)
    }

    @Test
    fun `a wrong current password changes nothing`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.signIn()
        graph.biometrics.save(BiometricChallenge(Cipher.getInstance("AES/GCM/NoPadding"), true), "sam@example.test", "old password")

        val output = graph.changePassword()(ChangePassword.Input("not it", "new password 1")).toList().last()

        assertEquals(AuthError.WrongPassword, (output as Failed).error)
        assertEquals("old password", graph.accountRemote.password)
        assertEquals("refresh", graph.local.session?.refreshToken)
        assertEquals("old password", graph.biometrics.savedCredentials?.password)
    }

    @Test
    fun `a new password shorter than the registration rule isn't sent`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.signIn()

        val output = graph.changePassword()(ChangePassword.Input("old password", "short")).toList().last()

        assertEquals(AuthError.Validation(AuthField.PASSWORD), (output as Failed).error)
        assertTrue(graph.accountRemote.calls.isEmpty())
    }

    @Test
    fun `the new password is saved for fingerprint sign-in of the signed-in account`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.signIn()
        val challenge = graph.biometrics.prepareEncrypt().let { (it as com.example.domain.Result.Success).data }

        graph.saveBiometricPassword()(SaveBiometricPasswordInput(challenge, "new password 1")).toList()

        assertEquals("sam@example.test", graph.biometrics.savedCredentials?.email)
        assertEquals("new password 1", graph.biometrics.savedCredentials?.password)
    }

    // Delete account

    @Test
    fun `deleting the account signs out here and turns fingerprint sign-in off`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.signIn()
        graph.biometrics.save(BiometricChallenge(Cipher.getInstance("AES/GCM/NoPadding"), true), "sam@example.test", "old password")

        val output = graph.deleteAccount()("old password").toList().last()

        assertTrue(output is Success)
        assertTrue(graph.accountRemote.deleted)
        assertEquals(SessionState.SignedOut, graph.sessions.state.value)
        assertNull(graph.local.session)
        assertNull(graph.biometrics.savedCredentials)
    }

    @Test
    fun `a wrong password keeps the account and the session`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.signIn()

        val output = graph.deleteAccount()("not it").toList().last()

        assertEquals(AuthError.WrongPassword, (output as Failed).error)
        assertTrue(graph.sessions.state.value is SessionState.SignedIn)
    }

    @Test
    fun `offline, nothing is deleted`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.signIn()
        graph.accountRemote.error = AuthError.Network

        val output = graph.deleteAccount()("old password").toList().last()

        assertEquals(AuthError.Network, (output as Failed).error)
        assertTrue(graph.sessions.state.value is SessionState.SignedIn)
    }

    // The settings ViewModel

    private fun TestScope.viewModel(
        graph: AuthTestGraph,
        bus: AssistantCommandBus = AssistantCommandBus(),
        setMode: SetServerModeUseCase = graph.setServerMode(),
    ): ServerSettingsViewModel {
        return ServerSettingsViewModel(
            observeSettingsUseCase = ObserveServerSettingsUseCase(graph.modes, graph.sessions, graph.biometrics, graph.health, graph.config),
            observeAssistantCommandsUseCase = ObserveAssistantCommandsUseCase(bus),
            reportAssistantOutcomeUseCase = ReportAssistantOutcomeUseCase(bus),
            handleServerModeCommandUseCase = HandleServerModeCommandUseCase(graph.modes, setMode),
            setServerModeUseCase = setMode,
            setBiometricSignInUseCase = SetBiometricSignInUseCase(graph.biometrics),
            signOutAccountUseCase = SignOutAccountUseCase(graph.account),
            changePasswordUseCase = graph.changePassword(),
            deleteAccountUseCase = graph.deleteAccount(),
            prepareBiometricEnrollmentUseCase = PrepareBiometricEnrollmentUseCase(graph.biometrics),
            saveBiometricPasswordUseCase = graph.saveBiometricPassword(),
        )
    }

    @Test
    fun `debug offers the server switch, staging and release don't`() = runTest {
        val debug = AuthTestGraph(backgroundScope).apply { signIn() }
        assertEquals(true, viewModel(debug).state.value.settings?.showServerOption)

        val release = AuthTestGraph(backgroundScope).apply {
            serverOnly = true
            modes.setMode(AppMode.SERVER)
            signIn()
        }
        val settings = viewModel(release).state.value.settings
        assertEquals(false, settings?.showServerOption)
        assertEquals("sam@example.test", settings?.email) // the account part is still there
    }

    private fun ServerSettingsViewModel.fillPasswords(current: String, new: String) {
        onAction(ServerSettingsAction.OnChangePasswordClick)
        onAction(ServerSettingsAction.OnCurrentPasswordChange(current))
        onAction(ServerSettingsAction.OnNewPasswordChange(new))
    }

    @Test
    fun `a wrong current password shows on that field and keeps the dialog open`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.signIn()
        val vm = viewModel(graph)

        vm.fillPasswords("not it", "new password 1")
        vm.onAction(ServerSettingsAction.OnDialogConfirm)

        val dialog = vm.state.value.dialog as ServerSettingsDialog.ChangePassword
        assertEquals(UiText.StringResource(R.string.auth_error_wrong_password), dialog.currentError)
        assertNull(dialog.newError)
        assertEquals(false, dialog.isSubmitting)
    }

    @Test
    fun `a too short new password shows on the new password field`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.signIn()
        val vm = viewModel(graph)

        vm.fillPasswords("old password", "short")
        vm.onAction(ServerSettingsAction.OnDialogConfirm)

        val dialog = vm.state.value.dialog as ServerSettingsDialog.ChangePassword
        assertNull(dialog.currentError)
        assertTrue(dialog.newError != null)
    }

    @Test
    fun `without fingerprint sign-in, a password change just says it's done`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.signIn()
        val vm = viewModel(graph)

        vm.events.test {
            vm.fillPasswords("old password", "new password 1")
            vm.onAction(ServerSettingsAction.OnDialogConfirm)

            expectNoEvents()
        }
        assertNull(vm.state.value.dialog)
        assertEquals(UiText.StringResource(R.string.settings_password_changed), vm.state.value.notice)
    }

    @Test
    fun `with fingerprint sign-in, the fingerprint is asked for and the new password saved`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.signIn()
        graph.biometrics.save(BiometricChallenge(Cipher.getInstance("AES/GCM/NoPadding"), true), "sam@example.test", "old password")
        val vm = viewModel(graph)

        vm.events.test {
            vm.fillPasswords("old password", "new password 1")
            vm.onAction(ServerSettingsAction.OnDialogConfirm)

            assertTrue(awaitItem() is ServerSettingsEvent.ShowBiometricPrompt)
        }
        assertTrue(vm.state.value.isBusy)

        vm.onAction(ServerSettingsAction.OnBiometricResult(BiometricPromptResult.SUCCEEDED))

        assertEquals("new password 1", graph.biometrics.savedCredentials?.password)
        assertEquals(false, vm.state.value.isBusy)
        assertEquals(UiText.StringResource(R.string.settings_password_changed), vm.state.value.notice)
    }

    @Test
    fun `cancelling the fingerprint prompt leaves fingerprint sign-in off, and says so`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.signIn()
        graph.biometrics.save(BiometricChallenge(Cipher.getInstance("AES/GCM/NoPadding"), true), "sam@example.test", "old password")
        val vm = viewModel(graph)

        vm.events.test {
            vm.fillPasswords("old password", "new password 1")
            vm.onAction(ServerSettingsAction.OnDialogConfirm)
            awaitItem()
        }
        vm.onAction(ServerSettingsAction.OnBiometricResult(BiometricPromptResult.CANCELLED))

        assertNull(graph.biometrics.savedCredentials)
        assertEquals(false, vm.state.value.isBusy)
        assertEquals(UiText.StringResource(R.string.settings_password_changed_biometric_off), vm.state.value.notice)
    }

    @Test
    fun `deleting the account with the right password ends the session, a wrong one stays in the dialog`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.signIn()
        val vm = viewModel(graph)

        vm.onAction(ServerSettingsAction.OnDeleteAccountClick)
        vm.onAction(ServerSettingsAction.OnDeletePasswordChange("not it"))
        vm.onAction(ServerSettingsAction.OnDialogConfirm)
        val dialog = vm.state.value.dialog as ServerSettingsDialog.DeleteAccount
        assertEquals(UiText.StringResource(R.string.auth_error_wrong_password), dialog.passwordError)

        vm.onAction(ServerSettingsAction.OnDeletePasswordChange("old password"))
        vm.onAction(ServerSettingsAction.OnDialogConfirm)

        assertNull(vm.state.value.dialog)
        assertEquals(SessionState.SignedOut, graph.sessions.state.first())
    }

    // The assistant's server-mode command, handled output by output

    private val toServer = AuthRequest.SetServerMode(ServerModeChoice.SERVER).toCommand()

    @Test
    fun `the assistant's switch shows busy while it runs, then reports the answer`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.modes.setMode(AppMode.LOCAL)
        val answer = CompletableDeferred<ServerReachability>()
        val slowHealth = object : ServerHealthRepository {
            override val serverUrl = graph.health.serverUrl
            override suspend fun check() = answer.await()
        }
        val bus = AssistantCommandBus()
        val vm = viewModel(
            graph, bus,
            SetServerModeUseCase(graph.modes, graph.sessions, graph.account, graph.checks, slowHealth, testServerConfig()),
        )

        bus.outcomes.test {
            bus.dispatch(toServer)
            assertTrue(vm.state.value.isBusy)

            answer.complete(ServerReachability.REACHABLE)
            val outcome = awaitItem()
            assertEquals(AssistantOutcomeStatus.SUCCESS, outcome.status)
            assertEquals(AssistantMessage.Resource(R.string.assistant_server_mode_server), outcome.message)
        }
        assertEquals(false, vm.state.value.isBusy)
        assertEquals(AppMode.SERVER, graph.modes.current())
    }

    @Test
    fun `an assistant switch that fails reports why and leaves the section usable`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.modes.setMode(AppMode.LOCAL)
        graph.health.insecure = true
        val bus = AssistantCommandBus()
        val vm = viewModel(graph, bus)

        bus.outcomes.test {
            bus.dispatch(toServer)
            val outcome = awaitItem()
            assertEquals(AssistantOutcomeStatus.FAILED, outcome.status)
            assertEquals(
                AssistantMessage.Resource(R.string.assistant_server_mode_insecure, listOf(graph.health.serverUrl)),
                outcome.message
            )
        }
        assertEquals(false, vm.state.value.isBusy)
        assertEquals(AppMode.LOCAL, graph.modes.current())
    }

    @Test
    fun `an assistant command that isn't about the server mode is answered as invalid`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        val bus = AssistantCommandBus()
        viewModel(graph, bus)

        bus.outcomes.test {
            bus.dispatch(AssistantCommand("set_server_mode", AppDestination.SETTINGS, mapOf("mode" to "sometimes")))
            assertEquals(AssistantOutcomeStatus.INVALID_ARGUMENT, awaitItem().status)
        }
    }
}
