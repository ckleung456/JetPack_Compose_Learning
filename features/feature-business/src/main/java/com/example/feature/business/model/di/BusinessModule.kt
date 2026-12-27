package com.example.feature.business.model.di

import com.example.domain.assistant.AssistantSkill
import com.example.feature.business.BuildConfig
import com.example.feature.business.api.BusinessQueries
import com.example.feature.business.assistant.BusinessAssistantSkill
import com.example.feature.business.assistant.BusinessQueriesImpl
import dagger.multibindings.IntoSet
import com.example.feature.business.module.network.AuthInterceptor
import com.example.feature.business.module.network.BusinessApi
import com.example.feature.business.module.network.BusinessRemoteRepository
import com.example.feature.business.module.network.BusinessRemoteRepositoryImp
import com.example.network.FlowErrorHandlingCallAdapterFactory
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import com.example.network.HttpLogging
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import javax.inject.Singleton

@InstallIn(SingletonComponent::class)
@Module
abstract class BusinessModule {
    @Binds
    @Singleton
    abstract fun bindBusinessRepository(impl: BusinessRemoteRepositoryImp): BusinessRemoteRepository

    @Binds
    @IntoSet
    abstract fun bindAssistantSkill(impl: BusinessAssistantSkill): AssistantSkill

    /** Shared with other modules through :feature-business-api. */
    @Binds
    abstract fun bindBusinessQueries(impl: BusinessQueriesImpl): BusinessQueries

    companion object {
        @Singleton
        @Provides
        fun provideBusinessApi(
            authInterceptor: AuthInterceptor,
            adapterFactory: FlowErrorHandlingCallAdapterFactory
        ): BusinessApi {
            val client = OkHttpClient.Builder()
                .addInterceptor(authInterceptor)
                .apply {
                    if (BuildConfig.DEBUG) {
                        // BASIC: method, URL and status only. Yelp copies a rejected key into its error body, so bodies
                        // aren't logged here; HttpLogging also redacts the Authorization header that carries it.
                        addInterceptor(HttpLogging.interceptor(HttpLoggingInterceptor.Level.BASIC))
                    }
                }
                .build()
            return Retrofit.Builder()
                .client(client)
                .baseUrl(BuildConfig.YELP_SERVER_ENDPOINT)
                .addCallAdapterFactory(adapterFactory)
                // Strict parsing (no LENIENT) so malformed responses surface as errors instead of half-parsed data.
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(BusinessApi::class.java)
        }
    }
}
