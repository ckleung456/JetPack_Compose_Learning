package com.example.feature.video.ui.feed

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import app.cash.turbine.test
import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantOutcome
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.feature.video.FakeNetworkMonitor
import com.example.feature.video.FakePlaybackEngineFactory
import com.example.feature.video.FakeVideoSettingsRepository
import com.example.feature.video.MainDispatcherRule
import com.example.feature.video.R
import com.example.feature.video.api.VideoRequest
import com.example.feature.video.instantApi
import com.example.feature.video.model.domain.ItemPlaybackState
import com.example.feature.video.model.domain.PlaybackEngineType
import com.example.feature.video.model.domain.VideoFeedAction
import com.example.feature.video.model.domain.VideoFeedEvent
import com.example.feature.video.model.domain.VideoSettings
import com.example.feature.video.module.domain.FeedConfig
import com.example.feature.video.module.domain.VideoRepositoryImpl
import com.example.feature.video.module.domain.VideoSettingsRepository
import com.example.feature.video.module.network.FakeVideoRemoteDataSource
import com.example.feature.video.player.PreloadConfig
import com.example.feature.video.usecase.GetVideoFeedUseCase
import com.example.feature.video.usecase.ObserveVideoSettingsUseCase
import com.example.feature.video.usecase.SetAutoplayUseCase
import com.example.feature.video.usecase.SetPlaybackEngineUseCase
import com.example.feature.video.videos
import com.example.shared.lib.assistant.AssistantCommandBus
import com.example.shared.lib.assistant.ObserveAssistantCommandsUseCase
import com.example.shared.lib.assistant.ReportAssistantOutcomeUseCase
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert
import org.junit.Rule
import org.junit.Test

class VideoFeedViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val settings = FakeVideoSettingsRepository()
    private val engines = FakePlaybackEngineFactory()
    private val network = FakeNetworkMonitor()
    private val bus = AssistantCommandBus()

    private fun viewModel(
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
        settingsRepository: VideoSettingsRepository = settings,
    ) = VideoFeedViewModel(
        savedStateHandle = savedStateHandle,
        getVideoFeedUseCase = GetVideoFeedUseCase(
            VideoRepositoryImpl(
                FakeVideoRemoteDataSource(
                    instantApi()
                ), FeedConfig()
            )
        ),
        observeVideoSettingsUseCase = ObserveVideoSettingsUseCase(settingsRepository),
        setAutoplayUseCase = SetAutoplayUseCase(settings),
        setPlaybackEngineUseCase = SetPlaybackEngineUseCase(settings),
        engineFactory = engines,
        networkMonitor = network,
        preloadConfig = PreloadConfig(),
        observeAssistantCommandsUseCase = ObserveAssistantCommandsUseCase(bus),
        reportAssistantOutcomeUseCase = ReportAssistantOutcomeUseCase(bus),
    )

    private fun VideoFeedViewModel.showFirstPage() {
        onAction(VideoFeedAction.ScreenStarted)
        onAction(VideoFeedAction.PageSettled(0, videos(0, 1, 2, 3)))
    }

    @Test
    fun `creates the saved engine and hands it the window around the settled page`() {
        settings.state.value = VideoSettings(engine = PlaybackEngineType.PLAYER_POOL)
        val vm = viewModel()
        vm.showFirstPage()

        Assert.assertEquals(PlaybackEngineType.PLAYER_POOL, engines.created.single().type)
        Assert.assertEquals(0 to setOf(0, 1, 2, 3), engines.current.windows.last())
        Assert.assertEquals(1, vm.state.value.windowBehind)
        Assert.assertEquals(3, vm.state.value.windowAhead)
    }

    @Test
    fun `with autoplay on the settled video plays`() {
        val vm = viewModel()
        vm.showFirstPage()
        Assert.assertTrue(vm.state.value.isPlaying)
        Assert.assertTrue(engines.current.isPlaying)

        vm.onAction(VideoFeedAction.PageSettled(1, videos(0, 1, 2, 3, 4)))
        Assert.assertEquals(1, vm.state.value.currentIndex)
        Assert.assertTrue(engines.current.isPlaying)
    }

    @Test
    fun `the load-more page pauses, and the first video of the next page plays when it arrives`() {
        val vm = viewModel()
        vm.showFirstPage()
        vm.onAction(VideoFeedAction.PageSettled(3, videos(2, 3)))
        Assert.assertTrue(engines.current.isPlaying)

        // Swiped past the last loaded video while the next page is loading.
        vm.onAction(VideoFeedAction.LoadMoreSettled)
        Assert.assertFalse(engines.current.isPlaying)
        Assert.assertEquals(3, vm.state.value.currentIndex)

        // It arrived: the pager is now on its first video.
        vm.onAction(VideoFeedAction.PageSettled(4, videos(3, 4, 5, 6, 7)))
        Assert.assertEquals(4, vm.state.value.currentIndex)
        Assert.assertEquals(4 to setOf(3, 4, 5, 6, 7), engines.current.windows.last())
        Assert.assertTrue(engines.current.isPlaying)
    }

    @Test
    fun `swiping back from the load-more page resumes the last video`() {
        val vm = viewModel()
        vm.showFirstPage()
        vm.onAction(VideoFeedAction.PageSettled(3, videos(2, 3)))
        vm.onAction(VideoFeedAction.LoadMoreSettled)

        vm.onAction(VideoFeedAction.PageSettled(3, videos(2, 3)))
        Assert.assertTrue(engines.current.isPlaying)
    }

    @Test
    fun `settings that can't be read fall back to the defaults and say so`() = runTest {
        val unreadable = object : VideoSettingsRepository {
            override val settings: Flow<VideoSettings> =
                flow { throw IllegalStateException("corrupt") }

            override suspend fun setAutoplay(enabled: Boolean) = Unit
            override suspend fun setEngine(engine: PlaybackEngineType) = Unit
        }
        val vm = viewModel(settingsRepository = unreadable)
        vm.showFirstPage()

        Assert.assertTrue(vm.state.value.settingsLoaded)
        Assert.assertEquals(VideoSettings().engine, engines.current.type)
        Assert.assertTrue("autoplay defaults to on", engines.current.isPlaying)
        vm.events.test {
            Assert.assertEquals(
                VideoFeedEvent.ShowMessage(R.string.video_settings_load_failed),
                awaitItem()
            )
        }
    }

    @Test
    fun `with autoplay off the settled video waits for a tap`() {
        settings.state.value = VideoSettings(autoplay = false)
        val vm = viewModel()
        vm.showFirstPage()
        Assert.assertFalse(engines.current.isPlaying)

        vm.onAction(VideoFeedAction.TogglePlayPause)
        Assert.assertTrue(engines.current.isPlaying)

        // A new page starts paused again.
        vm.onAction(VideoFeedAction.PageSettled(1, videos(0, 1, 2)))
        Assert.assertFalse(engines.current.isPlaying)
    }

    @Test
    fun `new neighbours loading for the same page don't reset play or pause`() {
        val vm = viewModel()
        vm.showFirstPage()
        vm.onAction(VideoFeedAction.TogglePlayPause) // user paused
        vm.onAction(VideoFeedAction.PageSettled(0, videos(0, 1, 2, 3, 4)))
        Assert.assertFalse(engines.current.isPlaying)
        Assert.assertEquals(0 to setOf(0, 1, 2, 3, 4), engines.current.windows.last())
    }

    @Test
    fun `plays only while the screen is started and remembers the position when stopped`() {
        val saved = SavedStateHandle()
        val vm = viewModel(saved)
        vm.onAction(VideoFeedAction.PageSettled(0, videos(0, 1)))
        Assert.assertFalse(engines.current.isPlaying)

        vm.onAction(VideoFeedAction.ScreenStarted)
        Assert.assertTrue(engines.current.isPlaying)

        engines.current.position = 4_200
        vm.onAction(VideoFeedAction.ScreenStopped)
        Assert.assertFalse(engines.current.isPlaying)
        Assert.assertEquals(4_200L, saved.get<Long>(VideoFeedViewModel.KEY_POSITION))
        Assert.assertEquals(0, saved.get<Int>(VideoFeedViewModel.KEY_INDEX))
    }

    @Test
    fun `restores the page and position after process death`() {
        val saved = SavedStateHandle().apply {
            set(VideoFeedViewModel.KEY_INDEX, 7)
            set(VideoFeedViewModel.KEY_POSITION, 5_000L)
        }
        val vm = viewModel(saved)
        Assert.assertEquals(7, vm.state.value.currentIndex)

        vm.onAction(VideoFeedAction.PageSettled(7, videos(6, 7, 8)))
        Assert.assertEquals(listOf(5_000L), engines.current.seeks)
    }

    @Test
    fun `toggling autoplay saves it, and turning it on starts the current video`() = runTest {
        settings.state.value = VideoSettings(autoplay = false)
        val vm = viewModel()
        vm.showFirstPage()

        vm.onAction(VideoFeedAction.ToggleAutoplay)
        Assert.assertTrue(settings.state.value.autoplay)
        Assert.assertTrue(vm.state.value.autoplayEnabled)
        Assert.assertTrue(engines.current.isPlaying)

        // Turning it off from the screen leaves the video that's playing alone.
        vm.onAction(VideoFeedAction.SetAutoplay(false))
        Assert.assertFalse(settings.state.value.autoplay)
        Assert.assertTrue(engines.current.isPlaying)
    }

    @Test
    fun `switching engines releases the old one and resumes at the same spot`() {
        val vm = viewModel()
        vm.showFirstPage()
        val old = engines.current
        old.position = 1_234

        vm.onAction(VideoFeedAction.SelectEngine(PlaybackEngineType.PLAYER_POOL))

        Assert.assertEquals(PlaybackEngineType.PLAYER_POOL, settings.state.value.engine)
        Assert.assertTrue(old.released)
        val new = engines.current
        Assert.assertEquals(PlaybackEngineType.PLAYER_POOL, new.type)
        Assert.assertEquals(0 to setOf(0, 1, 2, 3), new.windows.single())
        Assert.assertEquals(listOf(1_234L), new.seeks)
        Assert.assertTrue(new.isPlaying)
        Assert.assertEquals(PlaybackEngineType.PLAYER_POOL, vm.state.value.engineType)
    }

    @Test
    fun `a failed save shows a message`() = runTest {
        val vm = viewModel()
        settings.failWrites = true
        vm.events.test {
            vm.onAction(VideoFeedAction.ToggleAutoplay)
            Assert.assertEquals(
                VideoFeedEvent.ShowMessage(R.string.video_settings_save_failed),
                awaitItem()
            )
        }
        Assert.assertTrue(settings.state.value.autoplay)
    }

    @Test
    fun `when the connection returns it retries the failed video and the feed`() = runTest {
        network.isOnline.value = false
        val vm = viewModel()
        vm.showFirstPage()
        Assert.assertFalse(vm.state.value.isOnline)
        engines.current.setState(0, ItemPlaybackState.Error("offline"))

        vm.events.test {
            network.isOnline.value = true
            Assert.assertEquals(VideoFeedEvent.RetryFeed, awaitItem())
        }
        Assert.assertEquals(listOf(0), engines.current.retries)
        Assert.assertTrue(vm.state.value.isOnline)
    }

    @Test
    fun `playback states come from the active engine`() {
        val vm = viewModel()
        vm.showFirstPage()
        engines.current.setState(0, ItemPlaybackState.Buffering)
        Assert.assertEquals(ItemPlaybackState.Buffering, vm.state.value.playbackStates[0])
    }

    @Test
    fun `releases the engine when cleared`() {
        val vm = viewModel()
        vm.showFirstPage()
        val engine = engines.current
        // onCleared is protected; ViewModelStore.clear() is how the framework calls it.
        val store = ViewModelStore()
        store.put("vm", vm)
        store.clear()
        Assert.assertTrue(engine.released)
    }

    // region Assistant

    private suspend fun TestScope.runCommand(command: AssistantCommand): AssistantOutcome {
        val answer = async(start = CoroutineStart.UNDISPATCHED) { bus.outcomes.first { it.commandId == command.id } }
        bus.dispatch(command)
        return answer.await()
    }

    @Test
    fun `assistant opens the feed without autoplay, saving it and pausing the video`() = runTest {
        val vm = viewModel()
        vm.showFirstPage()
        Assert.assertTrue(engines.current.isPlaying)

        val outcome = runCommand(VideoRequest.OpenFeed(autoplay = false).toCommand())

        Assert.assertEquals(AssistantOutcomeStatus.SUCCESS, outcome.status)
        Assert.assertEquals(
            AssistantMessage.Resource(R.string.assistant_video_opened_autoplay_off),
            outcome.message
        )
        Assert.assertFalse(settings.state.value.autoplay)
        Assert.assertFalse(vm.state.value.isPlaying)
        Assert.assertFalse(engines.current.isPlaying)
    }

    @Test
    fun `assistant opening the feed without a choice keeps the setting`() = runTest {
        settings.state.value = VideoSettings(autoplay = false)
        viewModel().showFirstPage()

        val outcome = runCommand(VideoRequest.OpenFeed().toCommand())

        Assert.assertEquals(
            AssistantMessage.Resource(R.string.assistant_video_opened),
            outcome.message
        )
        Assert.assertFalse(settings.state.value.autoplay)
    }

    @Test
    fun `assistant turns autoplay on and the current video starts`() = runTest {
        settings.state.value = VideoSettings(autoplay = false)
        val vm = viewModel()
        vm.showFirstPage()

        val outcome = runCommand(VideoRequest.SetAutoplay(enabled = true).toCommand())

        Assert.assertEquals(
            AssistantMessage.Resource(R.string.assistant_video_autoplay_on),
            outcome.message
        )
        Assert.assertTrue(settings.state.value.autoplay)
        Assert.assertTrue(engines.current.isPlaying)
    }

    @Test
    fun `assistant reports a failed save and a malformed command`() = runTest {
        viewModel().showFirstPage()
        settings.failWrites = true
        Assert.assertEquals(
            AssistantOutcomeStatus.FAILED,
            runCommand(VideoRequest.SetAutoplay(false).toCommand()).status
        )

        val malformed = AssistantCommand(
            "set_video_autoplay",
            AppDestination.VIDEO,
            mapOf("autoplay" to "sometimes")
        )
        Assert.assertEquals(AssistantOutcomeStatus.INVALID_ARGUMENT, runCommand(malformed).status)
    }

    // endregion
}