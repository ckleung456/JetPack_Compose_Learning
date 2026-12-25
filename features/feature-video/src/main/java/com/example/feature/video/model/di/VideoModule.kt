package com.example.feature.video.model.di

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.example.domain.assistant.AssistantSkill
import com.example.feature.video.assistant.VideoAssistantSkill
import com.example.feature.video.ui.settings.VideoSettingsSection
import com.example.presentation.settings.SettingsSection
import com.example.feature.video.module.domain.FeedConfig
import com.example.feature.video.module.domain.VideoRepository
import com.example.feature.video.module.domain.VideoRepositoryImpl
import com.example.feature.video.module.domain.VideoSettingsRepository
import com.example.feature.video.module.domain.VideoSettingsRepositoryImpl
import com.example.feature.video.module.network.FakeApiConfig
import com.example.feature.video.module.network.FakeVideoRemoteDataSource
import com.example.feature.video.module.network.VideoRemoteDataSource
import com.example.feature.video.player.DefaultPlaybackEngineFactory
import com.example.feature.video.player.PlaybackEngineFactory
import com.example.feature.video.player.PreloadConfig
import com.example.feature.video.player.common.MediaSourceFactoryProvider
import com.example.feature.video.player.common.VideoCache
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import java.io.File
import javax.inject.Singleton

@InstallIn(SingletonComponent::class)
@Module
abstract class VideoModule {
    @Binds
    @Singleton
    abstract fun bindVideoRemoteDataSource(impl: FakeVideoRemoteDataSource): VideoRemoteDataSource

    @Binds
    @Singleton
    abstract fun bindVideoRepository(impl: VideoRepositoryImpl): VideoRepository

    @Binds
    @Singleton
    abstract fun bindVideoSettingsRepository(impl: VideoSettingsRepositoryImpl): VideoSettingsRepository

    @Binds
    abstract fun bindPlaybackEngineFactory(impl: DefaultPlaybackEngineFactory): PlaybackEngineFactory

    @Binds
    @IntoSet
    abstract fun bindAssistantSkill(impl: VideoAssistantSkill): AssistantSkill

    @Binds
    @IntoSet
    abstract fun bindSettingsSection(impl: VideoSettingsSection): SettingsSection

    companion object {
        @Provides
        fun provideFakeApiConfig(): FakeApiConfig = FakeApiConfig()

        @Provides
        fun provideFeedConfig(): FeedConfig = FeedConfig()

        @Provides
        fun providePreloadConfig(): PreloadConfig = PreloadConfig()

        @OptIn(UnstableApi::class)
        @Provides
        @Singleton
        @VideoCache
        fun provideVideoCache(@ApplicationContext context: Context): Cache = SimpleCache(
            File(context.cacheDir, "video_cache"),
            LeastRecentlyUsedCacheEvictor(MediaSourceFactoryProvider.CACHE_BYTES),
            StandaloneDatabaseProvider(context),
        )
    }
}
