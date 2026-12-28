package com.example.feature.auth.ui

import com.example.feature.auth.model.domain.ConnectionBanner
import androidx.lifecycle.SavedStateHandle
import com.example.auth.model.AuthError
import com.example.auth.model.SessionState
import com.example.feature.auth.AuthTestGraph
import com.example.feature.auth.MainDispatcherRule
import com.example.feature.auth.R
import com.example.feature.auth.model.domain.AuthValidation
import com.example.feature.auth.model.domain.RegisterAction
import com.example.feature.auth.ui.register.RegisterViewModel
import com.example.presentation.model.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RegisterViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var graph: AuthTestGraph

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.viewModel(
        handle: SavedStateHandle = SavedStateHandle(),
        biometricCapable: Boolean = false,
        setUp: AuthTestGraph.() -> Unit = {},
    ): RegisterViewModel {
        // Unconfined on the test scheduler, so the session restore (started at construction) is done at once.
        graph = AuthTestGraph(
            CoroutineScope(
                backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)
            )
        )
        graph.biometrics.capable = biometricCapable
        graph.setUp()
        return RegisterViewModel(
            handle,
            graph.register(),
            graph.enrollmentFlow(),
            graph.connectionWatcher(),
        )
    }

    private fun RegisterViewModel.fill(
        name: String = "Sam",
        email: String = "sam@example.test",
        password: String = "long-enough"
    ) {
        onAction(RegisterAction.OnDisplayNameChange(name))
        onAction(RegisterAction.OnEmailChange(email))
        onAction(RegisterAction.OnPasswordChange(password))
    }

    @Test
    fun `registering signs in with the chosen display name`() = runTest {
        val vm = viewModel()
        vm.fill(name = "Sam")
        vm.onAction(RegisterAction.OnSubmit)

        assertEquals("Sam", (graph.sessions.state.value as SessionState.SignedIn).user.displayName)
    }

    @Test
    fun `a short password is explained under the password field`() = runTest {
        val vm = viewModel()
        vm.fill(password = "short")
        vm.onAction(RegisterAction.OnSubmit)

        assertEquals(
            UiText.StringResource(
                R.string.auth_error_password_short,
                AuthValidation.MIN_PASSWORD_LENGTH
            ),
            vm.state.value.errors.password,
        )
        assertFalse(vm.state.value.isSubmitting)
    }

    @Test
    fun `a taken email is shown under the email field and cleared on edit`() = runTest {
        val vm = viewModel()
        graph.remote.error = AuthError.EmailTaken
        vm.fill()
        vm.onAction(RegisterAction.OnSubmit)
        assertEquals(
            UiText.StringResource(R.string.auth_error_email_taken),
            vm.state.value.errors.email
        )

        vm.onAction(RegisterAction.OnEmailChange("sam2@example.test"))
        assertNull(vm.state.value.errors.email)
    }

    @Test
    fun `offline shows the connection banner instead of a form error, and it goes when the network is back`() = runTest {
        val vm = viewModel()
        graph.remote.error = AuthError.Network
        vm.fill()
        vm.onAction(RegisterAction.OnSubmit)

        assertEquals(ConnectionBanner.SHOWN, vm.state.value.connectionBanner)
        assertNull(vm.state.value.errors.form)
        assertTrue(vm.state.value.canSubmit)

        graph.network.state.value = false
        graph.network.state.value = true
        assertNull(vm.state.value.connectionBanner)
    }

    @Test
    fun `the banner shows when the server can't be reached on open, and retry clears it`() = runTest {
        val vm = viewModel(setUp = { health.reachable = false })
        assertEquals(ConnectionBanner.SHOWN, vm.state.value.connectionBanner)

        graph.health.reachable = true
        vm.onAction(RegisterAction.OnRetryConnection)

        assertNull(vm.state.value.connectionBanner)
    }

    @Test
    fun `name and email survive process death, the password does not`() = runTest {
        val handle = SavedStateHandle()
        viewModel(handle).fill(name = "Sam", email = "sam@example.test", password = "long-enough")

        val restored = viewModel(handle).state.value

        assertEquals("Sam", restored.displayName)
        assertEquals("sam@example.test", restored.email)
        assertEquals("", restored.password)
    }

    @Test
    fun `a retry of the same submission sends the same idempotency key`() = runTest {
        val vm = viewModel()
        vm.fill()
        graph.remote.error = AuthError.Network // e.g. the 201 was lost
        vm.onAction(RegisterAction.OnSubmit)
        graph.remote.error = null
        vm.onAction(RegisterAction.OnSubmit)

        val (first, retry) = graph.remote.registerKeys
        assertNotNull(first)
        assertEquals(first, retry)
    }

    @Test
    fun `changing the name or email starts a new submission, changing only the password does not`() =
        runTest {
            val vm = viewModel()
            vm.fill()
            graph.remote.error = AuthError.Network
            vm.onAction(RegisterAction.OnSubmit)
            vm.onAction(RegisterAction.OnPasswordChange("another-password"))
            vm.onAction(RegisterAction.OnSubmit)
            vm.onAction(RegisterAction.OnEmailChange("sam2@example.test"))
            vm.onAction(RegisterAction.OnSubmit)
            vm.onAction(RegisterAction.OnDisplayNameChange("Sammy"))
            vm.onAction(RegisterAction.OnSubmit)

            val keys = graph.remote.registerKeys
            assertEquals(keys[0], keys[1])
            assertEquals(3, keys.toSet().size)
        }

    @Test
    fun `the key survives process death, so the retry after it is still the same submission`() =
        runTest {
            val handle = SavedStateHandle()
            val before = viewModel(handle)
            before.fill()
            graph.remote.error = AuthError.Network
            before.onAction(RegisterAction.OnSubmit)
            val firstKey = graph.remote.registerKeys.single()

            val after = viewModel(handle) // a new graph too: only the SavedStateHandle carries over
            after.onAction(RegisterAction.OnPasswordChange("long-enough")) // the password is never saved
            after.onAction(RegisterAction.OnSubmit)

            assertEquals(firstKey, graph.remote.registerKeys.single())
        }

    @Test
    fun `a submission still running on the server says so`() = runTest {
        val vm = viewModel()
        graph.remote.error = AuthError.RequestInProgress
        vm.fill()
        vm.onAction(RegisterAction.OnSubmit)

        assertEquals(
            UiText.StringResource(R.string.auth_error_in_progress),
            vm.state.value.errors.form
        )
        assertFalse(vm.state.value.isSubmitting)
    }
}
