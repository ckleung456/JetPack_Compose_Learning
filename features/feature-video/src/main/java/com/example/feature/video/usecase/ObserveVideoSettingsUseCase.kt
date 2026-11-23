package com.example.feature.video.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.video.model.domain.VideoSettings
import com.example.feature.video.module.domain.VideoSettingsRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/** The saved feed settings, updated whenever any of them changes. */
@ViewModelScoped
class ObserveVideoSettingsUseCase @Inject constructor(
    private val repository: VideoSettingsRepository,
) : FlowUseCase<Unit, VideoSettings, VideoSettings>() {
    override suspend fun flowWork(input: Unit): Flow<VideoSettings> = repository.settings

    override suspend fun onSucceedDataHandling(intermediate: VideoSettings): UseCaseOutputWithStatus.Success<VideoSettings> =
        UseCaseOutputWithStatus.Success(intermediate)
}
