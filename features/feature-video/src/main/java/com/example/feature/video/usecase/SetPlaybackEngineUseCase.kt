package com.example.feature.video.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.video.model.domain.PlaybackEngineType
import com.example.feature.video.module.domain.VideoSettingsRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/** Saves which playback engine preloads the feed. Emits the saved value once and completes. */
@ViewModelScoped
class SetPlaybackEngineUseCase @Inject constructor(
    private val repository: VideoSettingsRepository,
) : FlowUseCase<PlaybackEngineType, PlaybackEngineType, PlaybackEngineType>() {
    override suspend fun flowWork(input: PlaybackEngineType): Flow<PlaybackEngineType> = flow {
        repository.setEngine(input)
        emit(input)
    }

    override suspend fun onSucceedDataHandling(intermediate: PlaybackEngineType) = UseCaseOutputWithStatus.Success(intermediate)
}
