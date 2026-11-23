package com.example.feature.video.usecase

import app.cash.turbine.test
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.video.module.domain.VideoSettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import org.junit.Assert.assertTrue
import com.example.feature.video.FakeVideoSettingsRepository
import com.example.feature.video.model.domain.PlaybackEngineType
import com.example.feature.video.model.domain.VideoSettings
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ObserveVideoSettingsUseCaseTest {

    private val repository = FakeVideoSettingsRepository()
    private val useCase = ObserveVideoSettingsUseCase(repository)

    @Test
    fun `emits the saved settings, then every change`() = runTest {
        useCase(Unit).test {
            assertEquals(UseCaseOutputWithStatus.Progress<VideoSettings>(), awaitItem())
            assertEquals(UseCaseOutputWithStatus.Success(VideoSettings()), awaitItem())

            repository.state.update { it.copy(autoplay = false) }
            assertEquals(UseCaseOutputWithStatus.Success(VideoSettings(autoplay = false)), awaitItem())

            repository.state.update { it.copy(engine = PlaybackEngineType.PLAYER_POOL) }
            assertEquals(UseCaseOutputWithStatus.Success(VideoSettings(autoplay = false, engine = PlaybackEngineType.PLAYER_POOL)), awaitItem())
        }
    }

    @Test
    fun `a failure reading the settings is reported, not thrown`() = runTest {
        val failing = ObserveVideoSettingsUseCase(object : VideoSettingsRepository {
            override val settings: Flow<VideoSettings> = flow { throw IllegalStateException("corrupt") }
            override suspend fun setAutoplay(enabled: Boolean) = Unit
            override suspend fun setEngine(engine: PlaybackEngineType) = Unit
        })

        val outputs = failing(Unit).toList()

        assertEquals(2, outputs.size)
        assertTrue(outputs.last() is UseCaseOutputWithStatus.Failed)
    }
}
