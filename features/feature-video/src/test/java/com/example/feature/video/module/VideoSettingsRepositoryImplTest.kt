package com.example.feature.video.module

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.feature.video.model.domain.PlaybackEngineType
import com.example.feature.video.model.domain.VideoSettings
import com.example.feature.video.module.domain.VideoSettingsRepositoryImpl
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class VideoSettingsRepositoryImplTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `defaults, then saved values survive a new repository on the same file`() = runTest(UnconfinedTestDispatcher()) {
        val file = File(folder.root, "video_settings_${Random.nextInt()}.preferences_pb")
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { file })
        val repository = VideoSettingsRepositoryImpl(store)
        assertEquals(VideoSettings(), repository.settings.first())

        repository.setAutoplay(false)
        repository.setEngine(PlaybackEngineType.PLAYER_POOL)

        assertEquals(VideoSettings(autoplay = false, engine = PlaybackEngineType.PLAYER_POOL), VideoSettingsRepositoryImpl(store).settings.first())
    }
}
