package com.example.feature.video.module

import androidx.paging.testing.asSnapshot
import com.example.feature.video.instantApi
import com.example.feature.video.module.domain.FeedConfig
import com.example.feature.video.module.domain.VideoRepositoryImpl
import com.example.feature.video.module.network.FakeVideoRemoteDataSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoRepositoryImplTest {
    @Test
    fun `without a total the list grows a page at a time as the end is reached, then stops`() = runTest {
        val repository = VideoRepositoryImpl(
            FakeVideoRemoteDataSource(instantApi(totalVideos = 25, reportsTotal = false)),
            FeedConfig(pageSize = 10, prefetchDistance = 3),
        )
        val firstPage = repository.getVideoFeed().asSnapshot()
        assertEquals("only the first page, no placeholders after it", 10, firstPage.size)

        val loaded = repository.getVideoFeed().asSnapshot { appendScrollWhile { true } }
        assertEquals((0 until 25).map { "video-$it" }, loaded.map { it.id })
    }

    @Test
    fun `scrolling loads further pages in order`() = runTest {
        val repository = VideoRepositoryImpl(FakeVideoRemoteDataSource(instantApi(totalVideos = 60)), FeedConfig(pageSize = 10, prefetchDistance = 3))
        val loaded = repository.getVideoFeed().asSnapshot { scrollTo(index = 25) }
        assertTrue("loaded ${loaded.size}", loaded.size >= 26)
        assertEquals(loaded.indices.map { "video-$it" }, loaded.map { it.id })
    }

    @Test
    fun `opens around a restored index`() = runTest {
        val repository = VideoRepositoryImpl(FakeVideoRemoteDataSource(instantApi(totalVideos = 60)), FeedConfig(pageSize = 10, prefetchDistance = 3))
        val loaded = repository.getVideoFeed(initialIndex = 40).asSnapshot()
        assertTrue(loaded.any { it.id == "video-40" })
        assertTrue(loaded.none { it.id == "video-0" })
    }
}
