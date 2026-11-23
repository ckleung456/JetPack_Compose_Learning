package com.example.feature.video.module

import com.example.feature.video.instantApi
import com.example.feature.video.module.network.FakeApiConfig
import com.example.feature.video.module.network.FakeVideoRemoteDataSource
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class FakeVideoRemoteDataSourceTest {
    @Test
    fun `pages through a stable catalog and reports the end`() = runTest {
        val api = FakeVideoRemoteDataSource(instantApi(totalVideos = 25))
        val first = api.getVideos(offset = 0, limit = 10)
        assertEquals((0 until 10).map { "video-$it" }, first.videos.map { it.id })
        assertEquals(10, first.nextOffset)
        assertEquals(25, first.total)

        val last = api.getVideos(offset = 20, limit = 10)
        assertEquals(5, last.videos.size)
        assertNull(last.nextOffset)
        assertEquals(api.getVideos(0, 10), first) // same data every time, like a real backend
    }

    @Test
    fun `leaves out the total by default, like a cursor-based feed`() = runTest {
        val page = FakeVideoRemoteDataSource(FakeApiConfig(minDelayMillis = 0, maxDelayMillis = 0, totalVideos = 25)).getVideos(0, 10)
        assertNull(page.total)
        assertEquals(10, page.nextOffset)
    }

    @Test
    fun `waits like a network call`() = runTest {
        val api = FakeVideoRemoteDataSource(FakeApiConfig(minDelayMillis = 600, maxDelayMillis = 600))
        api.getVideos(0, 5)
        assertEquals(600, currentTime)
    }

    @Test(expected = IOException::class)
    fun `fails at the configured rate`() = runTest {
        FakeVideoRemoteDataSource(instantApi(failureRate = 1.0)).getVideos(0, 5)
    }

    @Test
    fun `every sample is a direct media URL ExoPlayer can play`() = runTest {
        val all = FakeVideoRemoteDataSource(instantApi(totalVideos = FakeVideoRemoteDataSource.SAMPLE_COUNT)).getVideos(0, 100).videos
        assertTrue(all.all { it.url.startsWith("https://") && (it.url.endsWith(".mp4") || it.url.endsWith(".m3u8")) })
        assertTrue(all.none { "youtube" in it.url })
    }
}
