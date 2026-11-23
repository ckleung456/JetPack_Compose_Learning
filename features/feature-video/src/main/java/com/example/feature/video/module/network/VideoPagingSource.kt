package com.example.feature.video.module.network

import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.example.feature.video.model.domain.Video
import com.example.feature.video.model.network.toDomain
import kotlin.coroutines.cancellation.CancellationException

/**
 * Pages the feed by offset. For refresh and append the key is where the page starts; for prepend it is where the
 * page ends (exclusive), so pages never overlap whatever their load size.
 *
 * Pages report [LoadResult.Page.itemsBefore] and, when the API knows the total, [LoadResult.Page.itemsAfter]. With
 * placeholders on, the list can then open straight at a restored index.
 */
class VideoPagingSource(
    private val remote: VideoRemoteDataSource,
) : PagingSource<Int, Video>() {

    override val jumpingSupported: Boolean get() = true

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Video> {
        val (start, size) = when (params) {
            is LoadParams.Prepend -> {
                val end = params.key
                val start = (end - params.loadSize).coerceAtLeast(0)
                start to end - start
            }
            else -> (params.key ?: 0).coerceAtLeast(0) to params.loadSize
        }
        if (size <= 0) return LoadResult.Page(emptyList(), prevKey = null, nextKey = null)
        return try {
            val page = remote.getVideos(offset = start, limit = size)
            val videos = page.videos.map { it.toDomain() }
            val loadedEnd = start + videos.size
            LoadResult.Page(
                data = videos,
                prevKey = start.takeIf { it > 0 },
                nextKey = page.nextOffset?.takeIf { videos.isNotEmpty() },
                itemsBefore = start,
                itemsAfter = page.total?.let { (it - loadedEnd).coerceAtLeast(0) } ?: LoadResult.Page.COUNT_UNDEFINED,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LoadResult.Error(e)
        }
    }

    /** Reloads around what the user is looking at, so a refresh keeps their place. */
    override fun getRefreshKey(state: PagingState<Int, Video>): Int? =
        state.anchorPosition?.let { anchor -> (anchor - state.config.pageSize / 2).coerceAtLeast(0) }
}
