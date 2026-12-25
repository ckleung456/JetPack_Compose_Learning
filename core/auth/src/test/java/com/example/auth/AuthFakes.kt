package com.example.auth

import com.example.auth.data.AuthRemoteRepository
import com.example.auth.data.SessionLocalRepository
import com.example.auth.data.StoredSession
import com.example.auth.model.AuthError
import com.example.auth.model.AuthGrant
import com.example.auth.model.AuthUser
import com.example.auth.session.AuthClock
import com.example.auth.session.SessionManager
import com.example.auth.session.SignOutHook
import com.example.domain.Result
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import javax.inject.Provider

const val NOW = 1_000_000L
val USER = AuthUser(id = "u1", email = "sam@example.test", displayName = "Sam")

fun grant(n: Int, accessExpiresAt: Long = NOW + 15 * 60_000, yelp: String? = null) = AuthGrant(
    user = USER,
    accessToken = "access-$n",
    accessExpiresAt = accessExpiresAt,
    refreshToken = "refresh-$n",
    refreshExpiresAt = NOW + 30L * 24 * 3600_000,
    yelpApiKey = yelp,
)

fun stored(n: Int, accessExpiresAt: Long = NOW + 15 * 60_000, refreshExpiresAt: Long = NOW + 3600_000) = StoredSession(
    userId = USER.id,
    email = USER.email,
    displayName = USER.displayName,
    accessToken = "access-$n",
    accessExpiresAt = accessExpiresAt,
    refreshToken = "refresh-$n",
    refreshExpiresAt = refreshExpiresAt,
)

class FakeSessionLocal(var session: StoredSession? = null) : SessionLocalRepository {
    var reads = 0
    var clears = 0
    override suspend fun read(): StoredSession? = session.also { reads++ }
    override suspend fun write(session: StoredSession) {
        this.session = session
    }
    override suspend fun clear() {
        clears++
        session = null
    }
}

/** Answers refreshes with the next numbered grant, or [refreshError]. [gate] holds a refresh until completed. */
class FakeAuthRemote : AuthRemoteRepository {
    val refreshedWith = mutableListOf<String>()
    var refreshError: AuthError? = null
    var gate: CompletableDeferred<Unit>? = null
    private var next = 2

    override suspend fun refresh(refreshToken: String): Result<AuthGrant, AuthError> {
        refreshedWith += refreshToken
        gate?.await()
        refreshError?.let { return Result.Error(it) }
        return Result.Success(grant(next++))
    }

    override suspend fun register(email: String, password: String, displayName: String, deviceId: String, idempotencyKey: String?) =
        Result.Success(grant(1))

    override suspend fun login(email: String, password: String, deviceId: String) = Result.Success(grant(1))
}

class RecordingHook : SignOutHook {
    var calls = 0
    override suspend fun onSignedOut() {
        calls++
    }
}

fun sessionManager(
    local: FakeSessionLocal,
    remote: FakeAuthRemote,
    scope: CoroutineScope,
    hook: RecordingHook = RecordingHook(),
    now: () -> Long = { NOW },
) = SessionManager(
    local = local,
    remote = remote,
    signOutHooks = Provider { setOf<SignOutHook>(hook) },
    clock = AuthClock { now() },
    scope = scope,
)

class FakePreferencesDataStore : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
    private val state = kotlinx.coroutines.flow.MutableStateFlow(androidx.datastore.preferences.core.emptyPreferences())
    override val data: kotlinx.coroutines.flow.Flow<androidx.datastore.preferences.core.Preferences> = state
    override suspend fun updateData(
        transform: suspend (t: androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences,
    ) = transform(state.value).also { state.value = it }
}
