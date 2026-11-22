package com.example.feature.assistant.di

import com.example.domain.assistant.AssistantSkill
import com.example.feature.assistant.domain.AssistantConfig
import com.example.feature.assistant.domain.GlobalAssistantSkill
import com.example.feature.assistant.nlu.AssistantIntentResolver
import com.example.feature.assistant.nlu.FtsIntentResolver
import com.example.feature.assistant.nlu.ResolverConfig
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

/**
 * Wires the assistant. Each feature adds its own [AssistantSkill] to the same set with `@Binds @IntoSet`, so the
 * assistant learns a feature's functions without depending on the feature.
 */
@InstallIn(SingletonComponent::class)
@Module
abstract class AssistantModule {
    @Binds
    abstract fun bindIntentResolver(impl: FtsIntentResolver): AssistantIntentResolver

    @Binds
    @IntoSet
    abstract fun bindGlobalSkill(impl: GlobalAssistantSkill): AssistantSkill

    companion object {
        @Provides
        fun provideResolverConfig(): ResolverConfig = ResolverConfig()

        @Provides
        fun provideAssistantConfig(): AssistantConfig = AssistantConfig()
    }
}
