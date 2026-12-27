package com.example.network

import okhttp3.logging.HttpLoggingInterceptor

/**
 * The one way to log HTTP traffic. Headers that carry credentials are always redacted, whatever the level: the Yelp
 * key, bearer tokens and cookies never reach logcat, which other apps with READ_LOGS and bug reports can see. Add it
 * only when `BuildConfig.DEBUG` (true for debug and the app's staging build, false for release).
 */
object HttpLogging {
    val REDACTED_HEADERS = listOf("Authorization", "Proxy-Authorization", "Cookie", "Set-Cookie")

    fun interceptor(
        level: HttpLoggingInterceptor.Level,
        logger: HttpLoggingInterceptor.Logger = HttpLoggingInterceptor.Logger.DEFAULT,
    ): HttpLoggingInterceptor = HttpLoggingInterceptor(logger).apply {
        REDACTED_HEADERS.forEach(::redactHeader)
        setLevel(level)
    }
}
