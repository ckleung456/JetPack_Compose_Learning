package com.example.feature.video.module

import androidx.paging.PagingSource
import com.example.feature.video.instantApi
import com.example.feature.video.model.domain.Video
import com.example.feature.video.module.network.FakeVideoRemoteDataSource
import com.example.feature.video.module.network.VideoPagingSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPagingSourceTest {
    private val source = VideoPagingSource(FakeVideoRemoteDataSource(instantApi(totalVideos = 30)))

    private suspend fun load(params: PagingSource.LoadParams<Int>) = source.load(params) as PagingSource.LoadResult.Page<Int, Video>

    @Test
    fun `refresh at an offset reports items before and after`() = runTest {
        val page = load(PagingSource.LoadParams.Refresh(key = 10, loadSize = 10, placeholdersEnabled = true))
        assertEquals("video-10", page.data.first().id)
        assertEquals(10, page.prevKey)
        assertEquals(20, page.nextKey)
        assertEquals(10, page.itemsBefore)
        assertEquals(10, page.itemsAfter)
    }

    @Test
    fun `without a total from the API the items after are unknown`() = runTest {
        val noTotal = VideoPagingSource(FakeVideoRemoteDataSource(instantApi(totalVideos = 30, reportsTotal = false)))
        val page = noTotal.load(PagingSource.LoadParams.Refresh(key = 10, loadSize = 10, placeholdersEnabled = true)) as PagingSource.LoadResult.Page<Int, Video>
        assertEquals(10, page.itemsBefore)
        assertEquals(PagingSource.LoadResult.Page.COUNT_UNDEFINED, page.itemsAfter)
        assertEquals(20, page.nextKey)
    }

    @Test
    fun `prepend loads the items just before its key without overlap`() = runTest {
        val page = load(PagingSource.LoadParams.Prepend(key = 4, loadSize = 10, placeholdersEnabled = true))
        assertEquals((0 until 4).map { "video-$it" }, page.data.map { it.id })
        assertNull(page.prevKey)
    }

    @Test
    fun `append stops at the end of the feed`() = runTest {
        val page = load(PagingSource.LoadParams.Append(key = 25, loadSize = 10, placeholdersEnabled = true))
        assertEquals(5, page.data.size)
        assertNull(page.nextKey)
    }

    @Test
    fun `a failing call becomes an error result`() = runTest {
        val failing = VideoPagingSource(FakeVideoRemoteDataSource(instantApi(failureRate = 1.0)))
        val result = failing.load(PagingSource.LoadParams.Refresh(key = null, loadSize = 10, placeholdersEnabled = true))
        assertTrue(result is PagingSource.LoadResult.Error)
    }
}
