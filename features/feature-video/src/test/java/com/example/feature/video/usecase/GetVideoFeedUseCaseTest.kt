package com.example.feature.video.usecase

import androidx.paging.testing.asSnapshot
import com.example.feature.video.instantApi
import com.example.feature.video.module.domain.FeedConfig
import com.example.feature.video.module.domain.VideoRepositoryImpl
import com.example.feature.video.module.network.FakeVideoRemoteDataSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GetVideoFeedUseCaseTest {

    private val useCase = GetVideoFeedUseCase(
        VideoRepositoryImpl(FakeVideoRemoteDataSource(instantApi(totalVideos = 60)), FeedConfig(pageSize = 10, prefetchDistance = 3)),
    )

    @Test
    fun `starts at the top by default`() = runTest {
        val loaded = useCase().asSnapshot()
        assertEquals("video-0", loaded.first().id)
    }

    @Test
    fun `opens around the given start index`() = runTest {
        val loaded = useCase(startIndex = 40).asSnapshot()
        assertTrue(loaded.any { it.id == "video-40" })
        assertTrue(loaded.none { it.id == "video-0" })
    }
}
