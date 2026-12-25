package com.example.auth.di

import javax.inject.Qualifier

/** The DataStore holding the encrypted session (its own file, apart from the app's preferences). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AuthSessionStore

/** App-lifetime scope for session work (restoring on start). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AuthScope

/**
 * An OkHttpClient that adds the access token to every request and refreshes it on a 401. For calls to our own
 * server only: never give it to a third-party API, which would receive the token.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AuthenticatedClient

/** An OkHttpClient without auth, for the endpoints that create sessions (login, register, refresh). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class PublicClient
