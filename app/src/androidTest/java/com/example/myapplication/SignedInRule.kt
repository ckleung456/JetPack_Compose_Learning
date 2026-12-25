package com.example.myapplication

import androidx.test.core.app.ApplicationProvider
import com.example.auth.di.AuthEntryPoint
import com.example.auth.mode.AppMode
import com.example.auth.model.AuthGrant
import com.example.auth.model.AuthUser
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.rules.ExternalResource

private val entryPoint
    get() = EntryPointAccessors.fromApplication(ApplicationProvider.getApplicationContext(), AuthEntryPoint::class.java)

/**
 * The app asks "have you started the local server?" on first launch, and in server mode opens on sign in. Tests of
 * the signed-in app use this rule (ordered before the compose/activity rule) to choose server mode and sign in a
 * test account in the running app first, and to undo both afterwards.
 *
 * The tokens are fake. No relay server is needed: the screens under test work without one. If a local relay is
 * running, it rejects them, and the app signs out on its first authenticated call. Stop the server for these tests.
 */
class SignedInRule(private val displayName: String = "Test User") : ExternalResource() {

    override fun before() = runBlocking {
        entryPoint.serverModes().setMode(AppMode.SERVER)
        val farFuture = System.currentTimeMillis() + 24 * 3_600_000L
        entryPoint.sessionManager().onSignedIn(
            AuthGrant(
                user = AuthUser(id = "instrumented-test-user", email = "test@example.test", displayName = displayName),
                accessToken = "test-access-token",
                accessExpiresAt = farFuture,
                refreshToken = "test-refresh-token",
                refreshExpiresAt = farFuture,
                yelpApiKey = null, // Business falls back to the build's key
            )
        )
    }

    override fun after() = runBlocking {
        entryPoint.sessionManager().signOutLocally()
        entryPoint.serverModes().setMode(AppMode.UNSET)
    }
}

/** Runs the app in [mode] (no server by default) with nobody signed in; puts the first-launch question back after. */
class ServerModeRule(private val mode: AppMode = AppMode.LOCAL) : ExternalResource() {
    override fun before() = runBlocking {
        entryPoint.sessionManager().signOutLocally()
        entryPoint.serverModes().setMode(mode)
    }

    override fun after() = runBlocking { entryPoint.serverModes().setMode(AppMode.UNSET) }
}
