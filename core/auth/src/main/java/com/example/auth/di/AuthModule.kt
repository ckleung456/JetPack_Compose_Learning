package com.example.auth.di

import com.example.auth.server.ServerConfig
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.example.auth.data.EncryptedSessionLocalRepository
import com.example.auth.data.KeystoreSessionCipher
import com.example.auth.data.SessionCipher
import com.example.auth.data.SessionLocalRepository
import com.example.auth.network.AuthHeaderInterceptor
import com.example.auth.network.TokenAuthenticator
import com.example.auth.session.AuthClock
import com.example.auth.session.SignOutHook
import com.example.shared.lib.di.DispatcherIO
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

/** Session storage and the authenticated HTTP client. The auth API itself is provided by `:feature-auth`. */
@Module
@InstallIn(SingletonComponent::class)
abstract class AuthModule {
    @Binds
    abstract fun bindCipher(impl: KeystoreSessionCipher): SessionCipher

    @Binds
    abstract fun bindSessionLocalRepository(impl: EncryptedSessionLocalRepository): SessionLocalRepository

    /** Features add cleanup with @IntoSet; declared so the set may be empty. */
    @Multibinds
    abstract fun signOutHooks(): Set<SignOutHook>

    companion object {
        private const val SESSION_FILE = "auth_session"

        @Provides
        @Singleton
        @AuthScope
        fun provideAuthScope(@DispatcherIO dispatcher: CoroutineDispatcher): CoroutineScope =
            CoroutineScope(SupervisorJob() + dispatcher)

        @Provides
        @Singleton
        @AuthSessionStore
        fun provideSessionStore(
            @ApplicationContext context: Context,
            @AuthScope scope: CoroutineScope,
        ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = scope,
            produceFile = { context.preferencesDataStoreFile(SESSION_FILE) },
        )

        @Provides
        fun provideClock(): AuthClock = AuthClock { System.currentTimeMillis() }

        /**
         * The base of every client for the app's own server (REST, the chat WebSocket, background calls), so all of
         * them get the server's pins (none in debug). Third-party APIs use their own clients.
         */
        @Provides
        @Singleton
        @PublicClient
        fun providePublicClient(server: ServerConfig): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .apply { server.certificatePinner()?.let { certificatePinner(it) } }
            .build()

        @Provides
        @Singleton
        @AuthenticatedClient
        fun provideAuthenticatedClient(
            @PublicClient base: OkHttpClient,
            header: AuthHeaderInterceptor,
            authenticator: TokenAuthenticator,
        ): OkHttpClient = base.newBuilder()
            .addInterceptor(header)
            .authenticator(authenticator)
            .build()
    }
}
