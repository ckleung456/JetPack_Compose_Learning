package com.example.auth.session

import com.example.auth.FakeAuthRemote
import com.example.auth.FakeSessionLocal
import com.example.auth.NOW
import com.example.auth.RecordingHook
import com.example.auth.USER
import com.example.auth.grant
import com.example.auth.model.AuthError
import com.example.auth.model.SessionState
import com.example.auth.sessionManager
import com.example.auth.stored
import com.example.domain.Result
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionManagerTest {

    private val local = FakeSessionLocal()
    private val remote = FakeAuthRemote()

    @Test
    fun `restores the stored session once per process and then serves it from memory`() = runTest {
        local.session = stored(1)
        val sessions = sessionManager(local, remote, backgroundScope)

        sessions.awaitRestored()
        repeat(3) { assertEquals("access-1", sessions.validAccessToken()) }

        assertEquals(SessionState.SignedIn(USER), sessions.state.value)
        assertEquals(1, local.reads)
    }

    @Test
    fun `nothing stored means signed out`() = runTest {
        val sessions = sessionManager(local, remote, backgroundScope)
        sessions.awaitRestored()

        assertEquals(SessionState.SignedOut, sessions.state.value)
        assertNull(sessions.validAccessToken())
    }

    @Test
    fun `a stored session whose refresh token expired is dropped`() = runTest {
        local.session = stored(1, refreshExpiresAt = NOW - 1)
        val sessions = sessionManager(local, remote, backgroundScope)
        sessions.awaitRestored()

        assertEquals(SessionState.SignedOut, sessions.state.value)
        assertEquals(1, local.clears)
    }

    @Test
    fun `an access token about to expire is refreshed before use, and the rotated pair is saved`() = runTest {
        local.session = stored(1, accessExpiresAt = NOW + SessionManager.REFRESH_MARGIN_MS - 1)
        val sessions = sessionManager(local, remote, backgroundScope)

        assertEquals("access-2", sessions.validAccessToken())
        assertEquals(listOf("refresh-1"), remote.refreshedWith)
        assertEquals("refresh-2", local.session?.refreshToken)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `concurrent refreshes for the same rejected token make one network call`() = runTest {
        local.session = stored(1)
        val sessions = sessionManager(local, remote, backgroundScope)
        sessions.awaitRestored()
        remote.gate = CompletableDeferred()

        val first = async { sessions.refresh("access-1") }
        val second = async { sessions.refresh("access-1") }
        runCurrent()
        remote.gate!!.complete(Unit)

        assertEquals(Result.Success("access-2"), first.await())
        assertEquals(Result.Success("access-2"), second.await())
        assertEquals(listOf("refresh-1"), remote.refreshedWith)
    }

    @Test
    fun `a refresh the server refuses signs out and runs the sign-out hooks`() = runTest {
        local.session = stored(1)
        val hook = RecordingHook()
        val sessions = sessionManager(local, remote, backgroundScope, hook)
        remote.refreshError = AuthError.SessionExpired

        assertEquals(Result.Error(AuthError.SessionExpired), sessions.refresh("access-1"))

        assertEquals(SessionState.SignedOut, sessions.state.value)
        assertNull(local.session)
        assertEquals(1, hook.calls)
    }

    @Test
    fun `a refresh that fails offline keeps the session`() = runTest {
        local.session = stored(1, accessExpiresAt = NOW)
        val sessions = sessionManager(local, remote, backgroundScope)
        remote.refreshError = AuthError.Network

        // The old token is still sent; the server decides.
        assertEquals("access-1", sessions.validAccessToken())
        assertEquals(SessionState.SignedIn(USER), sessions.state.value)
    }

    @Test
    fun `signing in keeps the yelp key in memory, signing out forgets everything`() = runTest {
        val hook = RecordingHook()
        val sessions = sessionManager(local, remote, backgroundScope, hook)
        sessions.onSignedIn(grant(1, yelp = "yelp-key"))
        assertEquals("yelp-key", sessions.yelpApiKey())
        assertEquals("refresh-1", local.session?.refreshToken)

        sessions.signOutLocally()

        assertNull(sessions.yelpApiKey())
        assertNull(sessions.currentAccessToken())
        assertNull(local.session)
        assertEquals(1, hook.calls)
    }

    @Test
    fun `a rename updates memory and the stored session`() = runTest {
        local.session = stored(1)
        val sessions = sessionManager(local, remote, backgroundScope)
        sessions.awaitRestored()

        sessions.onUserUpdated(USER.copy(displayName = "Robin"))

        assertEquals(SessionState.SignedIn(USER.copy(displayName = "Robin")), sessions.state.value)
        assertEquals("Robin", local.session?.displayName)
    }
}
