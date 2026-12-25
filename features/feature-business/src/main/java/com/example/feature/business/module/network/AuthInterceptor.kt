package com.example.feature.business.module.network

import com.example.auth.session.SessionManager
import com.example.feature.business.BuildConfig
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject

class AuthInterceptor @Inject constructor(
    private val sessions: SessionManager,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val key = sessions.yelpApiKey() ?: BuildConfig.YELP_API_TOKEN
        val request = chain.request().newBuilder()
            .header(HEADER_AUTH, "Bearer $key")
            .build()
        return chain.proceed(request)
    }

    companion object {
        const val HEADER_AUTH = "Authorization"
    }
}
