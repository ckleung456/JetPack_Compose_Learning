package com.example.auth.network

import com.example.auth.session.SessionManager
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Adds `Authorization: Bearer <access token>` to requests to our server. The token comes from memory; it is
 * refreshed first only when it is about to expire (see [SessionManager.validAccessToken]). OkHttp calls interceptors
 * on its own worker threads, so blocking here for that rare refresh doesn't block the UI.
 */
@Singleton
class AuthHeaderInterceptor @Inject constructor(
    private val sessions: SessionManager,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.header(HEADER) != null) return chain.proceed(request)
        val token = runBlocking { sessions.validAccessToken() } ?: return chain.proceed(request)
        return chain.proceed(request.newBuilder().header(HEADER, "Bearer $token").build())
    }

    companion object {
        const val HEADER = "Authorization"
    }
}
