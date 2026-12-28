package com.example.feature.auth.model.di

import com.example.auth.server.ServerConfig
import com.example.auth.data.AccountRemoteRepository
import com.example.auth.data.AuthRemoteRepository
import com.example.auth.di.AuthenticatedClient
import com.example.auth.di.PublicClient
import com.example.feature.auth.BuildConfig
import com.example.feature.auth.module.network.AccountApi
import com.example.feature.auth.module.network.AccountRemoteRepositoryImpl
import com.example.feature.auth.module.network.AuthApi
import com.example.feature.auth.module.network.AuthRemoteRepositoryImpl
import com.example.feature.auth.module.network.HealthApi
import com.example.feature.auth.module.network.ServerBaseUrl
import com.example.feature.auth.module.network.ServerHealthRepository
import com.example.feature.auth.module.network.ServerHealthRepositoryImpl
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.ElementsIntoSet
import dagger.multibindings.IntoSet
import com.example.domain.assistant.AssistantSkill
import com.example.feature.auth.assistant.AuthAssistantSkill
import com.example.feature.auth.ui.settings.ServerSettingsSection
import com.example.presentation.settings.SettingsSection
import okhttp3.OkHttpClient
import com.example.network.HttpLogging
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Provider
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AuthFeatureModule {
    @Binds
    abstract fun bindAuthRemote(impl: AuthRemoteRepositoryImpl): AuthRemoteRepository

    @Binds
    abstract fun bindAccountRemote(impl: AccountRemoteRepositoryImpl): AccountRemoteRepository

    @Binds
    abstract fun bindServerHealth(impl: ServerHealthRepositoryImpl): ServerHealthRepository

    @Binds
    @IntoSet
    abstract fun bindSettingsSection(impl: ServerSettingsSection): SettingsSection

    companion object {
        /**
         * The server-mode command, debug only: staging and release always use the server, so the assistant isn't
         * offered "switch to local mode" there.
         */
        @Provides
        @ElementsIntoSet
        fun provideAssistantSkills(
            config: ServerConfig,
            skill: Provider<AuthAssistantSkill>,
        ): Set<AssistantSkill> = if (config.serverOnly) emptySet() else setOf(skill.get())

        // The relay server's REST base comes from ServerConfig (the app's build type), e.g. http://10.0.2.2:8080/ in
        // debug; the clients carry its pins.
        @Provides
        @Singleton
        fun provideAuthApi(
            @PublicClient client: OkHttpClient,
            server: ServerConfig
        ): AuthApi =
            retrofit(
                client = client,
                server = server
            ).create(AuthApi::class.java)

        @Provides
        @ServerBaseUrl
        fun provideServerBaseUrl(server: ServerConfig): String = server.apiBaseUrl

        @Provides
        @Singleton
        fun provideHealthApi(
            @PublicClient client: OkHttpClient,
            server: ServerConfig
        ): HealthApi =
            retrofit(
                client = client.newBuilder().callTimeout(4, TimeUnit.SECONDS).build(),
                server = server,
            ).create(HealthApi::class.java)

        @Provides
        @Singleton
        fun provideAccountApi(
            @AuthenticatedClient client: OkHttpClient,
            server: ServerConfig
        ): AccountApi =
            retrofit(
                client = client,
                server = server
            ).create(AccountApi::class.java)

        private fun retrofit(
            client: OkHttpClient,
            server: ServerConfig
        ): Retrofit =
            Retrofit.Builder()
                .baseUrl(server.apiBaseUrl)
                .client(
                    client.newBuilder().apply {
                        if (BuildConfig.DEBUG) {
                            addInterceptor(HttpLogging.interceptor(HttpLoggingInterceptor.Level.BASIC))
                        }
                    }.build()
                )
                .addConverterFactory(GsonConverterFactory.create())
                .build()
    }
}
