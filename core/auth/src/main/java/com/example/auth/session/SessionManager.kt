package com.example.auth.session

import android.util.Log
import com.example.auth.data.AuthRemoteRepository
import com.example.auth.data.SessionLocalRepository
import com.example.auth.data.toStoredSession
import com.example.auth.data.toUser
import com.example.auth.di.AuthScope
import com.example.auth.model.AuthError
import com.example.auth.model.AuthGrant
import com.example.auth.model.AuthUser
import com.example.auth.model.SessionLive
import com.example.auth.model.SessionState
import com.example.domain.Result
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * The app's session, and the only place tokens are handled.
 *
 * - **Memory while the process lives.** The access token, its expiry, the user and the Yelp key are held in memory and
 *   served from there on every request ([currentAccessToken], [validAccessToken], [yelpApiKey]); no disk read per call.
 * - **Disk only across process death.** Everything is also written, encrypted, to [SessionLocalRepository]. It is
 *   read once when the process starts ([awaitRestored]), which is how a session survives the app being killed.
 * - **The refresh token is never kept in memory.** It is read from encrypted storage only inside [refresh], used
 *   once, and replaced by the rotated one.
 * - **One refresh at a time.** Concurrent 401s (several requests, the socket) share one refresh: callers pass the
 *   token that failed, and if it has already been replaced they get the new one without a second network call.
 */
@Singleton
class SessionManager @Inject constructor(
    private val local: SessionLocalRepository,
    private val remote: AuthRemoteRepository,
    private val signOutHooks: Provider<Set<@JvmSuppressWildcards SignOutHook>>, // A Provider: hooks (e.g. chat's) depend on clients that depend on this class, so they are resolved on first use.
    private val clock: AuthClock,
    @AuthScope scope: CoroutineScope,
) : SessionStateProvider {
    companion object {
        private const val TAG = "SessionManager"

        /** Refresh this long before the access token expires, so a request doesn't leave with a dying token. */
        const val REFRESH_MARGIN_MS = 60_000L
    }

    @Volatile
    private var live: SessionLive? = null
    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)
    private val mutex = Mutex()

    override val state: StateFlow<SessionState> = _state.asStateFlow()

    /** Reads the stored session once per process. Started right away so it is usually done before the UI asks. */
    private val restored: Deferred<Unit> = scope.async { restore() }

    suspend fun awaitRestored() = restored.await()

    val currentUser: AuthUser? get() = live?.user

    /** The access token in memory, as is (it may be about to expire). Null when signed out or not restored yet. */
    fun currentAccessToken(): String? = live?.accessToken

    /** The server-provided Yelp key, or null (signed out, or the server has none). */
    fun yelpApiKey(): String? = live?.yelpApiKey

    /**
     * An access token that is not about to expire, refreshing first if needed. Null when signed out. If the refresh
     * fails only because the network is down, the current token is returned and the server decides.
     */
    suspend fun validAccessToken(): String? {
        awaitRestored()
        val current = live ?: return null
        if (current.accessExpiresAt - clock.now() > REFRESH_MARGIN_MS) return current.accessToken
        return when (val result = refresh(failedToken = current.accessToken)) {
            is Result.Success -> result.data
            is Result.Error -> if (result.error == AuthError.SessionExpired) null else current.accessToken
        }
    }

    /**
     * Gets a new access token because [failedToken] was rejected (or is expiring). If another caller already
     * replaced it, returns that newer token without calling the server. On [AuthError.SessionExpired] the user is
     * signed out.
     */
    suspend fun refresh(failedToken: String?): Result<String, AuthError> = mutex.withLock {
        awaitRestored()
        val current = live ?: return Result.Error(AuthError.SessionExpired)
        val alreadyRefreshed = failedToken != null && current.accessToken != failedToken
        if (alreadyRefreshed && current.accessExpiresAt - clock.now() > REFRESH_MARGIN_MS) {
            return Result.Success(current.accessToken)
        }
        val stored = local.read() ?: run {
            signOutLocked()
            return Result.Error(AuthError.SessionExpired)
        }
        when (val result = remote.refresh(refreshToken = stored.refreshToken)) {
            is Result.Success -> {
                save(grant = result.data)
                Result.Success(result.data.accessToken)
            }

            is Result.Error -> {
                if (result.error == AuthError.SessionExpired) signOutLocked()
                result
            }
        }
    }

    /** A login or registration succeeded: keep the grant and become signed in. */
    suspend fun onSignedIn(grant: AuthGrant) = mutex.withLock {
        awaitRestored()
        save(grant = grant)
    }

    /** The account changed on the server (e.g. a new display name). */
    suspend fun onUserUpdated(user: AuthUser) = mutex.withLock {
        val current = live ?: return@withLock
        local.read()
            ?.let {
                local.write(
                    session = it.copy(
                        email = user.email,
                        displayName = user.displayName
                    )
                )
            }
        live = current.copy(user = user)
        _state.update {
            SessionState.SignedIn(user = user)
        }
    }

    /** Forgets the session on this device. Use [AccountService.signOut] to also end it on the server. */
    suspend fun signOutLocally() = mutex.withLock { signOutLocked() }

    private suspend fun restore() {
        val stored = runCatching { local.read() }.getOrNull()
        if (stored == null || stored.refreshExpiresAt <= clock.now()) {
            if (stored != null) local.clear()
            _state.value = SessionState.SignedOut
            return
        }
        // Even an expired access token is kept: the first request refreshes it.
        live = SessionLive(
            user = stored.toUser(),
            accessToken = stored.accessToken,
            accessExpiresAt = stored.accessExpiresAt,
            yelpApiKey = stored.yelpApiKey
        )
        _state.update {
            SessionState.SignedIn(user = stored.toUser())
        }
    }

    private suspend fun save(grant: AuthGrant) {
        // Disk first: if the process dies right after, the rotated refresh token must not be lost.
        local.write(session = grant.toStoredSession())
        live = SessionLive(
            user = grant.user,
            accessToken = grant.accessToken,
            accessExpiresAt = grant.accessExpiresAt,
            yelpApiKey = grant.yelpApiKey
        )
        _state.update {
            SessionState.SignedIn(user = grant.user)
        }
    }

    private suspend fun signOutLocked() {
        val wasSignedIn = live != null
        local.clear()
        live = null
        _state.value = SessionState.SignedOut
        if (!wasSignedIn) return
        for (hook in signOutHooks.get()) {
            try {
                hook.onSignedOut()
            } catch (e: Exception) {
                Log.w(TAG, "Sign-out cleanup failed", e)
            }
        }
    }
}
