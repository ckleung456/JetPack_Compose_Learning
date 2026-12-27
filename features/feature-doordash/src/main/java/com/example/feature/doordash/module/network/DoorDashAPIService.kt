package com.example.feature.doordash.module.network

import com.example.network.FlowErrorHandlingCallAdapterFactory
import com.example.feature.doordash.BuildConfig
import com.google.gson.GsonBuilder
import com.google.gson.Strictness
import okhttp3.OkHttpClient
import com.example.network.HttpLogging
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DoorDashAPIService @Inject constructor(
    private val adapterFactory: FlowErrorHandlingCallAdapterFactory
) {
    fun provideService(): DoorDashAPIs = Retrofit.Builder()
        .client(
            OkHttpClient.Builder().apply {
                // Debug builds only: release builds don't write traffic to logcat.
                if (BuildConfig.DEBUG) addInterceptor(HttpLogging.interceptor(HttpLoggingInterceptor.Level.BODY))
            }
                .build()
        )
        .baseUrl(BuildConfig.DOORDASH_SERVER_ENDPOINT)
        .addCallAdapterFactory(adapterFactory)
        .addConverterFactory(GsonConverterFactory.create(GsonBuilder().setStrictness(Strictness.LENIENT).create()))
        .build()
        .create(DoorDashAPIs::class.java)
}