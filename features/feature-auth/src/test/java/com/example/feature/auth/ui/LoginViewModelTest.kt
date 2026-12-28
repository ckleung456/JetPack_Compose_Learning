package com.example.feature.auth.ui

import com.example.feature.auth.model.domain.ConnectionBanner
import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.example.auth.model.AuthError
import com.example.auth.model.SessionState
import com.example.feature.auth.AuthTestGraph
import com.example.feature.auth.MainDispatcherRule
import com.example.feature.auth.R
import com.example.domain.Result
import com.example.feature.auth.model.domain.BiometricPurpose
import com.example.feature.auth.model.domain.LoginAction
import com.example.feature.auth.model.domain.LoginEvent
import com.example.feature.auth.ui.login.LoginViewModel
import com.example.presentation.biometric.BiometricPromptResult
import com.example.presentation.model.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LoginViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var graph: AuthTestGraph

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.viewModel(
        handle: SavedStateHandle = SavedStateHandle(),
        biometricCapable: Boolean = false,
        setUp: AuthTestGraph.() -> Unit = {},
    ): LoginViewModel {
        // Unconfined on the test scheduler, so the session restore (started at construction) is done at once.
        graph = AuthTestGraph(
            CoroutineScope(
                backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)
            )
        )
        graph.biometrics.capable = biometricCapable
        graph.setUp()
        return LoginViewModel(
            handle,
            graph.login(),
            graph.enrollmentFlow(),
            graph.observeBiometric(),
            graph.prepareBiometricSignIn(),
            graph.biometricSignIn(),
            graph.connectionWatcher(),
        )
    }

    private fun LoginViewModel.fill(
        email: String = "sam@example.test",
        password: String = "secret-123"
    ) {
        onAction(LoginAction.OnEmailChange(email))
        onAction(LoginAction.OnPasswordChange(password))
    }

    @Test
    fun `submit is enabled only once both fields are filled`() = runTest {
        val vm = viewModel()
        assertFalse(vm.state.value.canSubmit)
        vm.onAction(LoginAction.OnEmailChange("sam@example.test"))
        assertFalse(vm.state.value.canSubmit)
        vm.onAction(LoginAction.OnPasswordChange("x"))
        assertTrue(vm.state.value.canSubmit)
    }

    @Test
    fun `a successful sign in signs the session in and stays busy until the app takes over`() =
        runTest {
            val vm = viewModel()
            vm.fill()
            vm.onAction(LoginAction.OnSubmit)

            assertTrue(graph.sessions.state.value is SessionState.SignedIn)
            assertTrue(vm.state.value.isSubmitting)
        }

    @Test
    fun `wrong credentials show a form error, and typing clears it`() = runTest {
        val vm = viewModel()
        graph.remote.error = AuthError.InvalidCredentials
        vm.fill()
        vm.onAction(LoginAction.OnSubmit)

        assertFalse(vm.state.value.isSubmitting)
        assertEquals(
            UiText.StringResource(R.string.auth_error_invalid_credentials),
            vm.state.value.errors.form
        )

        vm.onAction(LoginAction.OnPasswordChange("other"))
        assertNull(vm.state.value.errors.form)
    }

    @Test
    fun `a malformed email is shown under the email field`() = runTest {
        val vm = viewModel()
        vm.fill(email = "sam")
        vm.onAction(LoginAction.OnSubmit)

        assertEquals(UiText.StringResource(R.string.auth_error_email), vm.state.value.errors.email)
        assertTrue(graph.remote.calls.isEmpty())
    }

    @Test
    fun `rate limiting says how long to wait`() = runTest {
        val vm = viewModel()
        graph.remote.error = AuthError.RateLimited(retryAfterSeconds = 30)
        vm.fill()
        vm.onAction(LoginAction.OnSubmit)

        assertEquals(
            UiText.StringResource(R.string.auth_error_rate_limited, 30),
            vm.state.value.errors.form
        )
    }

    @Test
    fun `the email survives process death but the password does not`() = runTest {
        val handle = SavedStateHandle()
        viewModel(handle).fill(email = "sam@example.test", password = "secret-123")

        val restored = viewModel(handle).state.value

        assertEquals("sam@example.test", restored.email)
        assertEquals("", restored.password)
        assertFalse(handle.keys().any { handle.get<Any>(it) == "secret-123" })
    }

    @Test
    fun `create account navigates to registration`() = runTest {
        val vm = viewModel()
        vm.events.test {
            vm.onAction(LoginAction.OnRegisterClick)
            assertEquals(LoginEvent.NavigateToRegister, awaitItem())
        }
    }

    @Test
    fun `after a password sign in, fingerprint sign-in is offered before the session starts`() =
        runTest {
            val vm = viewModel(biometricCapable = true)
            vm.fill()
            vm.onAction(LoginAction.OnSubmit)

            assertTrue(vm.state.value.isBiometricOfferShown)
            assertFalse(graph.sessions.state.value is SessionState.SignedIn)
        }

    @Test
    fun `accepting the offer prompts, then saves the password and signs in`() = runTest {
        val vm = viewModel(biometricCapable = true)
        vm.events.test {
            vm.fill(password = "secret-123")
            vm.onAction(LoginAction.OnSubmit)
            vm.onAction(LoginAction.OnEnableBiometricClick)

            val prompt = awaitItem() as LoginEvent.ShowBiometricPrompt
            assertEquals(BiometricPurpose.ENROLL, prompt.purpose)
            vm.onAction(LoginAction.OnBiometricResult(BiometricPromptResult.SUCCEEDED))
        }
        assertEquals("secret-123", graph.biometrics.savedCredentials?.password)
        assertTrue(graph.sessions.state.value is SessionState.SignedIn)
    }

    @Test
    fun `declining signs in, saves nothing and stops offering`() = runTest {
        val vm = viewModel(biometricCapable = true)
        vm.fill()
        vm.onAction(LoginAction.OnSubmit)
        vm.onAction(LoginAction.OnDeclineBiometricClick)

        assertTrue(graph.sessions.state.value is SessionState.SignedIn)
        assertNull(graph.biometrics.savedCredentials)
        assertFalse(graph.offerRule.shouldOffer("sam@example.test"))
    }

    @Test
    fun `a cancelled enrollment prompt still signs in`() = runTest {
        val vm = viewModel(biometricCapable = true)
        vm.events.test {
            vm.fill()
            vm.onAction(LoginAction.OnSubmit)
            vm.onAction(LoginAction.OnEnableBiometricClick)
            awaitItem()
            vm.onAction(LoginAction.OnBiometricResult(BiometricPromptResult.CANCELLED))
        }
        assertTrue(graph.sessions.state.value is SessionState.SignedIn)
        assertNull(graph.biometrics.savedCredentials)
    }

    @Test
    fun `with fingerprint sign-in set up, the screen offers it and prompts once by itself`() =
        runTest {
            val handle = SavedStateHandle()
            val vm = viewModel(handle, biometricCapable = true) {
                enroll(
                    "sam@example.test",
                    "secret-123"
                )
            }

            assertEquals("sam@example.test", vm.state.value.biometricEmail)
            vm.events.test {
                assertEquals(
                    BiometricPurpose.SIGN_IN,
                    (awaitItem() as LoginEvent.ShowBiometricPrompt).purpose
                )
                vm.onAction(LoginAction.OnBiometricResult(BiometricPromptResult.SUCCEEDED))
            }
            assertTrue(graph.sessions.state.value is SessionState.SignedIn)
            assertEquals(
                "login:sam@example.test:${graph.deviceIds.deviceId()}",
                graph.remote.calls.single()
            )

            // Recreated (e.g. after process death): no second automatic prompt.
            val again = viewModel(handle, biometricCapable = true) {
                enroll(
                    "sam@example.test",
                    "secret-123"
                )
            }
            again.events.test { expectNoEvents() }
        }

    @Test
    fun `a reachable server shows no banner, not even while it's checked`() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val vm = viewModel { health.gate = gate }
        assertNull(vm.state.value.connectionBanner)

        gate.complete(Unit)
        assertNull(vm.state.value.connectionBanner)
        assertEquals(1, graph.health.checks)
    }

    @Test
    fun `no server shows the sticky banner, and it goes once the network is back`() = runTest {
        val vm = viewModel { health.reachable = false }
        assertEquals(ConnectionBanner.SHOWN, vm.state.value.connectionBanner)

        graph.health.reachable = true
        graph.network.state.value = false
        assertEquals(ConnectionBanner.SHOWN, vm.state.value.connectionBanner) // offline: nothing to retry yet
        graph.network.state.value = true

        assertNull(vm.state.value.connectionBanner)
        assertEquals(2, graph.health.checks)
    }

    @Test
    fun `retry checks again, says connecting meanwhile, and hides the banner on success`() = runTest {
        val vm = viewModel { health.reachable = false }
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        graph.health.gate = gate
        graph.health.reachable = true

        vm.onAction(LoginAction.OnRetryConnection)
        assertEquals(ConnectionBanner.RETRYING, vm.state.value.connectionBanner)
        vm.onAction(LoginAction.OnRetryConnection) // ignored while it checks
        assertEquals(2, graph.health.checks)

        gate.complete(Unit)
        assertNull(vm.state.value.connectionBanner)
    }

    @Test
    fun `retry with the server still down keeps the banner`() = runTest {
        val vm = viewModel { health.reachable = false }

        vm.onAction(LoginAction.OnRetryConnection)

        assertEquals(ConnectionBanner.SHOWN, vm.state.value.connectionBanner)
        assertEquals(2, graph.health.checks)
    }

    @Test
    fun `a sign in that fails for lack of a connection shows the banner, not a form error`() = runTest {
        val vm = viewModel()
        graph.remote.error = AuthError.Network
        vm.fill()
        vm.onAction(LoginAction.OnSubmit)

        assertEquals(ConnectionBanner.SHOWN, vm.state.value.connectionBanner)
        assertNull(vm.state.value.errors.form)
        assertTrue(vm.state.value.canSubmit)
    }

    @Test
    fun `an unverified server shows the same banner`() = runTest {
        val vm = viewModel { health.insecure = true }
        assertEquals(ConnectionBanner.SHOWN, vm.state.value.connectionBanner)
    }

    @Test
    fun `the fingerprint prompt waits until the server can be reached`() = runTest {
        val vm = viewModel(biometricCapable = true) {
            health.reachable = false
            enroll("sam@example.test", "secret-123")
        }
        vm.events.test {
            expectNoEvents()

            graph.health.reachable = true
            vm.onAction(LoginAction.OnRetryConnection)

            assertEquals(BiometricPurpose.SIGN_IN, (awaitItem() as LoginEvent.ShowBiometricPrompt).purpose)
        }
    }

    @Test
    fun `cancelling the fingerprint prompt goes back to the password form`() = runTest {
        val vm = viewModel(biometricCapable = true) { enroll("sam@example.test", "secret-123") }
        vm.events.test {
            awaitItem()
            vm.onAction(LoginAction.OnBiometricResult(BiometricPromptResult.CANCELLED))
        }
        assertFalse(vm.state.value.isSubmitting)
        assertNull(vm.state.value.errors.form)
        assertTrue(graph.remote.calls.isEmpty())
    }

    @Test
    fun `changed fingerprints turn fingerprint sign-in off and say why`() = runTest {
        val vm = viewModel(biometricCapable = true) {
            enroll("sam@example.test", "secret-123")
            biometrics.invalidated = true
        }

        assertEquals(
            UiText.StringResource(R.string.auth_error_biometric_invalidated),
            vm.state.value.errors.form
        )
        assertNull(vm.state.value.biometricEmail)
    }

    @Test
    fun `a password changed elsewhere deletes the saved one`() = runTest {
        val vm = viewModel(biometricCapable = true) { enroll("sam@example.test", "old-password") }
        graph.remote.error = AuthError.InvalidCredentials
        vm.events.test {
            awaitItem()
            vm.onAction(LoginAction.OnBiometricResult(BiometricPromptResult.SUCCEEDED))
        }
        assertEquals(
            UiText.StringResource(R.string.auth_error_invalid_credentials),
            vm.state.value.errors.form
        )
        assertNull(graph.biometrics.savedCredentials)
    }

    private fun AuthTestGraph.enroll(email: String, password: String) =
        kotlinx.coroutines.runBlocking {
            biometrics.save(
                biometrics.prepareEncrypt().let { (it as Result.Success).data },
                email,
                password
            )
        }
}
