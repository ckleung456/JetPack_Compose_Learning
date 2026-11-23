package com.example.feature.video.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.video.FakeVideoSettingsRepository
import com.example.feature.video.model.domain.PlaybackEngineType
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SetPlaybackEngineUseCaseTest {

    private val repository = FakeVideoSettingsRepository()
    private val useCase = SetPlaybackEngineUseCase(repository)

    @Test
    fun `saves the engine, emits it once and completes`() = runTest {
        assertEquals(
            listOf(UseCaseOutputWithStatus.Progress(), UseCaseOutputWithStatus.Success(PlaybackEngineType.PLAYER_POOL)),
            useCase(PlaybackEngineType.PLAYER_POOL).toList(),
        )
        assertEquals(PlaybackEngineType.PLAYER_POOL, repository.state.value.engine)
    }

    @Test
    fun `a failed write is reported, not thrown, and nothing changes`() = runTest {
        repository.failWrites = true

        val outputs = useCase(PlaybackEngineType.PLAYER_POOL).toList()

        assertTrue("$outputs", outputs.last() is UseCaseOutputWithStatus.Failed)
        assertEquals(PlaybackEngineType.PRELOAD_MANAGER, repository.state.value.engine)
    }
}
