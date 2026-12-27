package com.example.feature.business.module.network

import com.example.auth.session.SessionManager
import com.example.feature.business.BuildConfig
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject

/**
 * Signs Yelp requests with the key the server sent with the session, else the debug build's own key
 * (`YELP_API_TOKEN`; release builds have none). With neither, the request goes out unsigned, and Yelp's 401 shows as
 * the tab's usual error.
 */
class AuthInterceptor @Inject constructor(
    private val sessions: SessionManager,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val key = yelpKey(sessions.yelpApiKey(), BuildConfig.YELP_API_TOKEN)
            ?: return chain.proceed(chain.request())
        val request = chain.request().newBuilder()
            .header(HEADER_AUTH, "Bearer $key")
            .build()
        return chain.proceed(request)
    }

    companion object {
        const val HEADER_AUTH = "Authorization"

        /** The server's key, else the build's [fallback]; null when both are blank. */
        internal fun yelpKey(fromSession: String?, fallback: String): String? =
            fromSession?.takeIf { it.isNotBlank() } ?: fallback.takeIf { it.isNotBlank() }
    }
}
