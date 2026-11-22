package com.example.feature.doordash.model.di

import com.example.domain.assistant.AssistantSkill
import com.example.feature.doordash.api.RestaurantQueries
import com.example.feature.doordash.assistant.DoordashAssistantSkill
import com.example.feature.doordash.assistant.RestaurantQueriesImpl
import com.example.feature.doordash.module.network.DoorDashAPIService
import dagger.multibindings.IntoSet
import com.example.feature.doordash.module.network.DoorDashAPIs
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@InstallIn(SingletonComponent::class)
@Module
class DoordashModule {

    @Singleton
    @Provides
    fun provideDoordashService(
        service: DoorDashAPIService
    ): DoorDashAPIs = service.provideService()

    @Provides
    @IntoSet
    fun provideAssistantSkill(skill: DoordashAssistantSkill): AssistantSkill = skill

    /** Shared with other modules through :feature-doordash-api. */
    @Provides
    fun provideRestaurantQueries(impl: RestaurantQueriesImpl): RestaurantQueries = impl

}