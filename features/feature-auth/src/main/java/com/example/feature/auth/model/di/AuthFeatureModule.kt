package com.example.feature.auth.model.di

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
import dagger.multibindings.IntoSet
import com.example.domain.assistant.AssistantSkill
import com.example.feature.auth.assistant.AuthAssistantSkill
import com.example.feature.auth.ui.settings.ServerSettingsSection
import com.example.presentation.settings.SettingsSection
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit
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

    @Binds
    @IntoSet
    abstract fun bindAssistantSkill(impl: AuthAssistantSkill): AssistantSkill

    companion object {
        /** The relay server's REST base, e.g. http://10.0.2.2:8080/ (always ends with a slash for Retrofit). */
        private val baseUrl =
            BuildConfig.AUTH_API_BASE_URL.let { if (it.endsWith("/")) it else "$it/" }

        @Provides
        @Singleton
        fun provideAuthApi(@PublicClient client: OkHttpClient): AuthApi =
            retrofit(client).create(AuthApi::class.java)

        @Provides
        @ServerBaseUrl
        fun provideServerBaseUrl(): String = baseUrl

        @Provides
        @Singleton
        fun provideHealthApi(@PublicClient client: OkHttpClient): HealthApi = retrofit(
            client.newBuilder().callTimeout(4, TimeUnit.SECONDS).build()
        ).create(HealthApi::class.java)

        @Provides
        @Singleton
        fun provideAccountApi(@AuthenticatedClient client: OkHttpClient): AccountApi =
            retrofit(client).create(AccountApi::class.java)

        private fun retrofit(client: OkHttpClient): Retrofit = Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(
                client.newBuilder().apply {
                    // Headers only, and never in release: bodies hold passwords and tokens.
                    if (BuildConfig.DEBUG) {
                        addInterceptor(
                            HttpLoggingInterceptor().setLevel(HttpLoggingInterceptor.Level.BASIC)
                        )
                    }
                }.build()
            )
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }
}
