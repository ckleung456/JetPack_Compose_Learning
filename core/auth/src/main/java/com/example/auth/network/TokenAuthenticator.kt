package com.example.auth.network

import com.example.auth.session.SessionManager
import com.example.domain.Result
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import javax.inject.Inject
import javax.inject.Singleton

/**
 * On a 401 from our server: refresh once and retry with the new token. If the refresh fails (session ended), give up;
 * [SessionManager] has signed the user out by then, which takes the UI back to the login screen.
 */
@Singleton
class TokenAuthenticator @Inject constructor(
    private val sessionManager: SessionManager,
) : Authenticator {
    companion object {
        private const val BEARER = "Bearer "
    }

    override fun authenticate(route: Route?, response: Response): Request? {
        if (response.priorResponseCount() >= 1) return null // already retried once
        val failed = response.request.header(AuthHeaderInterceptor.HEADER)?.removePrefix(BEARER)
        val result = runBlocking {
            sessionManager.refresh(failed)
        }
        val token = (result as? Result.Success)?.data ?: return null

        return response.request
            .newBuilder()
            .header(AuthHeaderInterceptor.HEADER, BEARER + token)
            .build()
    }

    private fun Response.priorResponseCount(): Int {
        var count = 0
        var prior = priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }
}
