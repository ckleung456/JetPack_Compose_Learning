package com.example.feature.video.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.video.module.domain.VideoSettingsRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/** Saves whether videos start on their own. Emits the saved value once and completes. */
@ViewModelScoped
class SetAutoplayUseCase @Inject constructor(
    private val repository: VideoSettingsRepository,
) : FlowUseCase<Boolean, Boolean, Boolean>() {
    override suspend fun flowWork(input: Boolean): Flow<Boolean> = flow {
        repository.setAutoplay(input)
        emit(input)
    }

    override suspend fun onSucceedDataHandling(intermediate: Boolean) = UseCaseOutputWithStatus.Success(intermediate)
}
