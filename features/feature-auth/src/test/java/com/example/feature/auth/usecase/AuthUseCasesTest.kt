package com.example.feature.auth.usecase

import com.example.auth.model.AuthError
import com.example.auth.model.AuthField
import com.example.auth.model.SessionState
import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.auth.AuthTestGraph
import com.example.feature.auth.model.domain.AuthValidation
import com.example.feature.auth.model.domain.CompleteSignInInput
import com.example.feature.auth.model.domain.LoginInput
import com.example.feature.auth.model.domain.RegisterInput
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthUseCasesTest {

    @Test
    fun `login normalizes the email and stages the session until it is completed`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.biometrics.capable = false
        val login = graph.login()

        val staged =
            (login(LoginInput("  Sam@Example.TEST ", "secret")).toList().last() as Success).result

        assertEquals("sam@example.test", staged.email)
        assertFalse(staged.offerBiometric)
        assertTrue(graph.remote.calls.single().startsWith("login:sam@example.test:"))
        graph.sessions.awaitRestored()
        assertEquals(SessionState.SignedOut, graph.sessions.state.value)

        graph.completeSignIn()(CompleteSignInInput(staged)).toList()
        assertTrue(graph.sessions.state.value is SessionState.SignedIn)
        assertEquals("refresh", graph.local.session?.refreshToken)
    }

    @Test
    fun `login rejects a malformed email or empty password without calling the server`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        val login = graph.login()

        assertEquals(
            AuthError.Validation(AuthField.EMAIL),
            (login(LoginInput("not-an-email", "secret")).toList().last() as Failed).error,
        )
        assertEquals(
            AuthError.Validation(AuthField.PASSWORD),
            (login(LoginInput("sam@example.test", "")).toList().last() as Failed).error,
        )
        assertTrue(graph.remote.calls.isEmpty())
    }

    @Test
    fun `wrong credentials are passed on and leave the user signed out`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        graph.remote.error = AuthError.InvalidCredentials
        val login = graph.login()

        val output = login(LoginInput("sam@example.test", "wrong-password")).toList().last()

        assertEquals(AuthError.InvalidCredentials, (output as Failed).error)
        graph.sessions.awaitRestored()
        assertEquals(SessionState.SignedOut, graph.sessions.state.value)
    }

    @Test
    fun `register sends the cleaned display name and the same device id every time`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        val register = graph.register()

        val output =
            register(RegisterInput("  Sam   Lee ", "sam@example.test", "long-enough")).toList()
                .last()

        assertEquals("Sam Lee", (output as Success).result.grant.user.displayName)
        val deviceId = graph.deviceIds.deviceId()
        assertEquals("register:sam@example.test:Sam Lee:$deviceId", graph.remote.calls.single())
    }

    @Test
    fun `register reports the first invalid field`() = runTest {
        val graph = AuthTestGraph(backgroundScope)
        val register = graph.register()
        val short = "x".repeat(AuthValidation.MIN_PASSWORD_LENGTH - 1)

        assertEquals(
            AuthError.Validation(AuthField.DISPLAY_NAME),
            (register(RegisterInput(" ", "bad", short)).toList().last() as Failed).error,
        )
        assertEquals(
            AuthError.Validation(AuthField.EMAIL),
            (register(RegisterInput("Sam", "bad", short)).toList().last() as Failed).error,
        )
        assertEquals(
            AuthError.Validation(AuthField.PASSWORD),
            (register(RegisterInput("Sam", "sam@example.test", short)).toList()
                .last() as Failed).error,
        )
        assertTrue(graph.remote.calls.isEmpty())
    }

    @Test
    fun `fingerprint sign-in is offered only when the device can, it is not set up for this email, and not declined`() =
        runTest {
            val graph = AuthTestGraph(backgroundScope)
            val rule = graph.offerRule
            assertTrue(rule.shouldOffer("sam@example.test"))

            graph.biometrics.capable = false
            assertFalse(rule.shouldOffer("sam@example.test"))
            graph.biometrics.capable = true

            graph.biometrics.setDeclined(true)
            assertFalse(rule.shouldOffer("sam@example.test"))
            graph.biometrics.setDeclined(false)

            val challenge =
                (graph.biometrics.prepareEncrypt() as com.example.domain.Result.Success).data
            graph.biometrics.save(challenge, "sam@example.test", "pw")
            assertFalse(rule.shouldOffer("sam@example.test"))
            assertTrue(rule.shouldOffer("other@example.test"))
        }

    @Test
    fun `turning fingerprint sign-in off deletes the saved password and stops the offer`() =
        runTest {
            val graph = AuthTestGraph(backgroundScope)
            val challenge =
                (graph.biometrics.prepareEncrypt() as com.example.domain.Result.Success).data
            graph.biometrics.save(challenge, "sam@example.test", "pw")

            SetBiometricSignInUseCase(graph.biometrics)(false).toList()
            assertNull(graph.biometrics.savedCredentials)
            assertFalse(graph.offerRule.shouldOffer("sam@example.test"))

            SetBiometricSignInUseCase(graph.biometrics)(true).toList()
            assertTrue(graph.offerRule.shouldOffer("sam@example.test"))
        }

    @Test
    fun `the sign-in form can be sent once both fields are filled`() {
        assertTrue(AuthValidation.canSubmitLogin(email = "sam@example.test", password = "x"))
        assertFalse(AuthValidation.canSubmitLogin(email = "  ", password = "secret password"))
        assertFalse(AuthValidation.canSubmitLogin(email = "sam@example.test", password = ""))
    }

    @Test
    fun `the registration form can be sent once every field is filled`() {
        assertTrue(AuthValidation.canSubmitRegister(displayName = "Sam", email = "sam@example.test", password = "x"))
        assertFalse(AuthValidation.canSubmitRegister(displayName = " ", email = "sam@example.test", password = "x"))
        assertFalse(AuthValidation.canSubmitRegister(displayName = "Sam", email = "", password = "x"))
        assertFalse(AuthValidation.canSubmitRegister(displayName = "Sam", email = "sam@example.test", password = ""))
    }
}
