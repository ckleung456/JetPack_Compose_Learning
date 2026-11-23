package com.example.feature.video.usecase

import androidx.paging.PagingData
import com.example.feature.video.model.domain.Video
import com.example.feature.video.module.domain.VideoRepository
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/**
 * The paged feed, opening around [invoke]'s start index. Not a [com.example.shared.lib.FlowUseCase]: PagingData
 * already carries loading and error state through its `LoadState`s.
 */
@ViewModelScoped
class GetVideoFeedUseCase @Inject constructor(
    private val repository: VideoRepository,
) {
    operator fun invoke(startIndex: Int = 0): Flow<PagingData<Video>> = repository.getVideoFeed(initialIndex = startIndex)
}
