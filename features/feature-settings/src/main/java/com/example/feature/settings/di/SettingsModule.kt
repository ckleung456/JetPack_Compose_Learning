package com.example.feature.settings.di

import com.example.presentation.settings.SettingsSection
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds

@Module
@InstallIn(SingletonComponent::class)
abstract class SettingsModule {
    /** The sections, contributed by the features they belong to (`@IntoSet SettingsSection`). */
    @Multibinds
    abstract fun sections(): Set<SettingsSection>
}
