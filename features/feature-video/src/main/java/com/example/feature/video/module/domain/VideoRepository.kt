package com.example.feature.video.module.domain

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import com.example.feature.video.model.domain.Video
import com.example.feature.video.module.network.VideoPagingSource
import com.example.feature.video.module.network.VideoRemoteDataSource
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/**
 * How the feed pages.
 *
 * @param pageSize videos per request.
 * @param prefetchDistance how close to the end of what's loaded the next page is requested.
 */
data class FeedConfig(
    val pageSize: Int = 10,
    val prefetchDistance: Int = 3,
) {
    init {
        require(pageSize > 0) { "pageSize must be positive" }
        require(prefetchDistance > 0) { "prefetchDistance must be positive" }
    }
}

interface VideoRepository {
    /** The feed, opening around [initialIndex] (e.g. restored after process death). */
    fun getVideoFeed(initialIndex: Int = 0): Flow<PagingData<Video>>
}

class VideoRepositoryImpl @Inject constructor(
    private val remote: VideoRemoteDataSource,
    private val config: FeedConfig,
) : VideoRepository {

    override fun getVideoFeed(initialIndex: Int): Flow<PagingData<Video>> = Pager(
        config = PagingConfig(
            pageSize = config.pageSize,
            prefetchDistance = config.prefetchDistance,
            initialLoadSize = config.pageSize,
            enablePlaceholders = true,
            jumpThreshold = config.pageSize * 3,
        ),
        initialKey = (initialIndex - config.pageSize / 2).coerceAtLeast(0),
        pagingSourceFactory = { VideoPagingSource(remote) },
    ).flow
}
