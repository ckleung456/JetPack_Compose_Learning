package com.example.feature.country.model.di

import com.example.domain.assistant.AssistantSkill
import com.example.feature.country.api.CountryQueries
import com.example.feature.country.assistant.CountryAssistantSkill
import com.example.feature.country.assistant.CountryQueriesImpl
import com.example.feature.country.module.network.CountryApiService
import dagger.multibindings.IntoSet
import com.example.feature.country.module.network.CountryApis
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import jakarta.inject.Singleton

@InstallIn(SingletonComponent::class)
@Module
class CountryModule {

    @Singleton
    @Provides
    fun provideCountryApiService(
        service: CountryApiService
    ): CountryApis = service.provideService()

    @Provides
    @IntoSet
    fun provideAssistantSkill(skill: CountryAssistantSkill): AssistantSkill = skill

    /** Shared with other modules through :feature-country-api. */
    @Provides
    fun provideCountryQueries(impl: CountryQueriesImpl): CountryQueries = impl

}