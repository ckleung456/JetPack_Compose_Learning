package com.example.feature.video

import androidx.media3.common.Player
import com.example.feature.video.model.domain.ItemPlaybackState
import com.example.feature.video.model.domain.PlaybackEngineType
import com.example.feature.video.model.domain.Video
import com.example.feature.video.model.domain.VideoSettings
import com.example.feature.video.module.domain.VideoSettingsRepository
import com.example.feature.video.module.network.FakeApiConfig
import com.example.network.connectivity.NetworkMonitor
import com.example.feature.video.player.PlaybackEngineFactory
import com.example.feature.video.player.VideoPlaybackEngine
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val dispatcher: TestDispatcher = UnconfinedTestDispatcher()
) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

/** The fake API with no delay, so paging tests run instantly. [reportsTotal] on gives placeholders for the whole feed. */
fun instantApi(totalVideos: Int = 60, failureRate: Double = 0.0, reportsTotal: Boolean = true) =
    FakeApiConfig(minDelayMillis = 0, maxDelayMillis = 0, failureRate = failureRate, totalVideos = totalVideos, reportsTotal = reportsTotal)

fun video(index: Int) = Video(
    id = "video-$index",
    title = "Video $index",
    author = "@author",
    description = "Description $index",
    videoUrl = "https://example.com/$index.mp4",
    thumbnailUrl = null,
)

fun videos(vararg indices: Int): Map<Int, Video> = indices.associateWith(::video)

class FakeVideoSettingsRepository(initial: VideoSettings = VideoSettings()) : VideoSettingsRepository {
    val state = MutableStateFlow(initial)
    var failWrites = false

    override val settings = state

    override suspend fun setAutoplay(enabled: Boolean) {
        if (failWrites) throw IOException("disk full")
        state.update { it.copy(autoplay = enabled) }
    }

    override suspend fun setEngine(engine: PlaybackEngineType) {
        if (failWrites) throw IOException("disk full")
        state.update { it.copy(engine = engine) }
    }
}

class FakeNetworkMonitor(online: Boolean = true) : NetworkMonitor {
    override val isOnline = MutableStateFlow(online)
}

/** Records what the ViewModel asks of it. */
class FakeVideoPlaybackEngine(override val type: PlaybackEngineType) : VideoPlaybackEngine {
    val windows = mutableListOf<Pair<Int, Set<Int>>>()
    val seeks = mutableListOf<Long>()
    val retries = mutableListOf<Int>()
    var isPlaying = false
        private set
    var released = false
        private set
    var position = 0L

    override val playbackStates = MutableStateFlow<ImmutableMap<Int, ItemPlaybackState>>(persistentMapOf())
    override val players = MutableStateFlow<ImmutableMap<Int, Player>>(persistentMapOf())

    fun setState(index: Int, state: ItemPlaybackState) = playbackStates.update { (it + (index to state)).toImmutableMap() }

    override fun updateWindow(current: Int, items: Map<Int, Video>) {
        check(!released) { "used after release" }
        windows += current to items.keys
    }

    override fun play() {
        isPlaying = true
    }

    override fun pause() {
        isPlaying = false
    }

    override fun retry(index: Int) {
        retries += index
    }

    override fun currentPosition(): Long = position

    override fun seekTo(positionMs: Long) {
        seeks += positionMs
    }

    override fun release() {
        released = true
        isPlaying = false
    }
}

class FakePlaybackEngineFactory : PlaybackEngineFactory {
    val created = mutableListOf<FakeVideoPlaybackEngine>()
    val current: FakeVideoPlaybackEngine get() = created.last()

    override fun create(type: PlaybackEngineType) = FakeVideoPlaybackEngine(type).also { created += it }
}
