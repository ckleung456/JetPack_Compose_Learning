package com.example.feature.video.ui.feed

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.feature.video.model.domain.ItemPlaybackState
import com.example.feature.video.model.domain.PlaybackEngineType
import com.example.feature.video.model.domain.Video
import com.example.feature.video.model.domain.VideoFeedAction
import com.example.feature.video.model.domain.VideoFeedState
import com.example.feature.video.ui.components.VideoTestTags
import com.example.feature.video.video
import com.example.feature.video.videos
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class VideoFeedScreenUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<VideoFeedAction>()

    private fun show(
        state: VideoFeedState = VideoFeedState(settingsLoaded = true, isPlaying = true),
        data: PagingData<Video> = PagingData.from(listOf(video(0), video(1), video(2))),
        isFullscreen: Boolean = false,
    ) {
        compose.setContent {
            val items = flowOf(data).collectAsLazyPagingItems()
            VideoFeedScreen(
                state = state,
                items = items,
                players = persistentMapOf(),
                isFullscreen = isFullscreen,
                snackbarHostState = SnackbarHostState(),
                onAction = { actions += it },
            )
        }
    }

    @Test
    fun `reports the settled page with the loaded items around it`() {
        show()
        compose.waitForIdle()
        Assert.assertTrue("$actions", VideoFeedAction.PageSettled(0, videos(0, 1, 2)) in actions)
    }

    @Test
    fun `autoplay toggle and settings button send their actions`() {
        show()
        compose.onNodeWithTag(VideoTestTags.AUTOPLAY_TOGGLE).performClick()
        compose.onNodeWithTag(VideoTestTags.SETTINGS_BUTTON).performClick()
        Assert.assertTrue(VideoFeedAction.ToggleAutoplay in actions)
        Assert.assertTrue(VideoFeedAction.OpenSettings in actions)
    }

    @Test
    fun `settings sheet switches autoplay and the playback engine`() {
        show(state = VideoFeedState(
            settingsLoaded = true,
            showSettings = true,
            autoplayEnabled = true
        )
        )
        compose.onNodeWithTag(VideoTestTags.SETTINGS_SHEET).assertIsDisplayed()
        compose.onNodeWithTag(VideoTestTags.SETTINGS_AUTOPLAY_SWITCH).performClick()
        compose.onNodeWithTag(VideoTestTags.ENGINE_OPTION_PREFIX + PlaybackEngineType.PLAYER_POOL.name).performClick()
        Assert.assertTrue("$actions", VideoFeedAction.SetAutoplay(false) in actions)
        Assert.assertTrue(
            "$actions",
            VideoFeedAction.SelectEngine(PlaybackEngineType.PLAYER_POOL) in actions
        )
    }

    @Test
    fun `a paused current video shows the play icon, tapping toggles`() {
        show(state = VideoFeedState(settingsLoaded = true, isPlaying = false))
        // The page is clickable, which merges its children's semantics; look in the unmerged tree.
        compose.onNodeWithTag(VideoTestTags.PLAY_ICON, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(VideoTestTags.page(0)).performClick()
        Assert.assertTrue(VideoFeedAction.TogglePlayPause in actions)
    }

    @Test
    fun `a failed video offers retry for that item`() {
        show(state = VideoFeedState(
            settingsLoaded = true,
            isPlaying = true,
            playbackStates = persistentMapOf(0 to ItemPlaybackState.Error("boom"))
        )
        )
        compose.onNodeWithTag(VideoTestTags.ITEM_ERROR, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `a failed first load shows a full screen retry`() {
        val failed = LoadStates(
            refresh = LoadState.Error(IOException("offline")),
            prepend = LoadState.NotLoading(false),
            append = LoadState.NotLoading(false)
        )
        show(data = PagingData.Companion.empty(sourceLoadStates = failed))
        compose.onNodeWithTag(VideoTestTags.FEED_ERROR).assertIsDisplayed()
    }

    @Test
    fun `offline shows a banner`() {
        show(state = VideoFeedState(settingsLoaded = true, isOnline = false))
        compose.onNodeWithTag(VideoTestTags.OFFLINE).assertIsDisplayed()
    }

    private fun oneVideoThen(append: LoadState) = PagingData.from(
        listOf(video(0)),
        sourceLoadStates = LoadStates(
            refresh = LoadState.NotLoading(false),
            prepend = LoadState.NotLoading(true),
            append = append
        ),
    )

    private fun swipeToNextPage() {
        compose.onNodeWithTag(VideoTestTags.PAGER).performTouchInput { swipeUp() }
        compose.waitForIdle()
    }

    @Test
    fun `swiping past the last loaded video shows loading more and pauses playback`() {
        show(data = oneVideoThen(append = LoadState.Loading))
        swipeToNextPage()

        compose.onNodeWithTag(VideoTestTags.LOAD_MORE, useUnmergedTree = true).assertIsDisplayed()
        Assert.assertEquals(VideoFeedAction.LoadMoreSettled, actions.last())
    }

    @Test
    fun `a failed load more offers retry`() {
        show(data = oneVideoThen(append = LoadState.Error(IOException("offline"))))
        swipeToNextPage()

        compose.onNodeWithTag(VideoTestTags.LOAD_MORE_ERROR, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `the end of the feed says so`() {
        show(data = oneVideoThen(append = LoadState.NotLoading(endOfPaginationReached = true)))
        swipeToNextPage()

        compose.onNodeWithTag(VideoTestTags.END_OF_FEED, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `fullscreen hides the controls`() {
        show(isFullscreen = true)
        compose.onNodeWithTag(VideoTestTags.PAGER).assertIsDisplayed()
        compose.onNodeWithTag(VideoTestTags.AUTOPLAY_TOGGLE).assertDoesNotExist()
    }
}