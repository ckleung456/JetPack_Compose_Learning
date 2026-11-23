package com.example.feature.video.ui.screens

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import com.example.feature.video.R
import com.example.feature.video.model.domain.Video
import com.example.feature.video.model.domain.VideoFeedAction
import com.example.feature.video.model.domain.VideoFeedEvent
import com.example.feature.video.model.domain.VideoFeedState
import com.example.feature.video.ui.components.ErrorMessage
import com.example.feature.video.ui.components.LoadMorePage
import com.example.feature.video.ui.components.VideoPage
import com.example.feature.video.ui.components.VideoSettingsSheet
import com.example.feature.video.ui.components.VideoTestTags
import com.example.feature.video.ui.components.VideoTopControls
import com.example.feature.video.ui.viewmodel.VideoFeedViewModel
import com.example.presentation.FullscreenEffect
import com.example.presentation.KeepScreenOnEffect
import com.example.shared.lib.ObserveAsEvents
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** The video feed with its ViewModel: events, lifecycle, orientation and fullscreen handling. */
@Composable
fun VideoFeedRoot(
    viewModel: VideoFeedViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val players by viewModel.players.collectAsStateWithLifecycle()
    val items = viewModel.feed.collectAsLazyPagingItems()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current

    ObserveAsEvents(viewModel.events) { event ->
        when (event) {
            is VideoFeedEvent.ShowMessage -> scope.launch { snackbarHostState.showSnackbar(resources.getString(event.messageId)) }
            VideoFeedEvent.RetryFeed -> items.retry()
        }
    }

    // Plays only while the screen is started and on screen: backgrounding the app or switching tabs pauses.
    LifecycleStartEffect(viewModel) {
        viewModel.onAction(VideoFeedAction.ScreenStarted)
        onStopOrDispose { viewModel.onAction(VideoFeedAction.ScreenStopped) }
    }

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    FullscreenEffect(enabled = isLandscape)
    KeepScreenOnEffect(enabled = state.isPlaying)

    VideoFeedScreen(
        state = state,
        items = items,
        players = players,
        isFullscreen = isLandscape,
        snackbarHostState = snackbarHostState,
        onAction = viewModel::onAction,
    )
}

/**
 * Portrait: a vertical, swipeable feed with controls on top. Fullscreen (landscape): the current video fills the
 * screen, swiping and overlays are off.
 */
@Composable
fun VideoFeedScreen(
    state: VideoFeedState,
    items: LazyPagingItems<Video>,
    players: ImmutableMap<Int, Player>,
    isFullscreen: Boolean,
    snackbarHostState: SnackbarHostState,
    onAction: (VideoFeedAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
        val refresh = items.loadState.refresh
        when {
            items.itemCount > 0 -> FeedPager(state, items, players, isFullscreen, onAction)
            refresh is LoadState.Error -> ErrorMessage(
                message = stringResource(R.string.video_feed_error),
                onRetry = items::retry,
                modifier = Modifier.align(Alignment.Center).testTag(VideoTestTags.FEED_ERROR),
            )
            refresh is LoadState.NotLoading && refresh.endOfPaginationReached -> Text(
                text = stringResource(R.string.video_feed_empty),
                color = Color.White,
                modifier = Modifier.align(Alignment.Center),
            )
            else -> CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).testTag(VideoTestTags.FEED_LOADING),
            )
        }

        if (!isFullscreen) {
            VideoTopControls(
                autoplayEnabled = state.autoplayEnabled,
                engineType = state.engineType,
                isOnline = state.isOnline,
                onToggleAutoplay = { onAction(VideoFeedAction.ToggleAutoplay) },
                onOpenSettings = { onAction(VideoFeedAction.OpenSettings) },
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }

        SnackbarHost(hostState = snackbarHostState, modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp))

        if (state.showSettings) {
            VideoSettingsSheet(
                autoplayEnabled = state.autoplayEnabled,
                engineType = state.engineType,
                onAutoplayChange = { onAction(VideoFeedAction.SetAutoplay(it)) },
                onEngineSelect = { onAction(VideoFeedAction.SelectEngine(it)) },
                onDismiss = { onAction(VideoFeedAction.CloseSettings) },
            )
        }
    }
}

@Composable
private fun FeedPager(
    state: VideoFeedState,
    items: LazyPagingItems<Video>,
    players: ImmutableMap<Int, Player>,
    isFullscreen: Boolean,
    onAction: (VideoFeedAction) -> Unit,
) {
    // Created once the list has items, so a restored index (rotation, process death) isn't clamped to an empty list.
    // One extra page after the loaded videos: the load-more page.
    val pagerState = rememberPagerState(initialPage = state.currentIndex.coerceIn(0, items.itemCount - 1)) { items.itemCount + 1 }

    // Report the settled page and the loaded items around it. Re-reports when neighbours finish loading. When the next
    // page arrives while on the load-more page, that index becomes its first video and is reported as a normal page.
    LaunchedEffect(pagerState, items, state.windowBehind, state.windowAhead) {
        snapshotFlow {
            val page = pagerState.settledPage
            if (page >= items.itemCount) return@snapshotFlow null
            val window = buildMap {
                for (index in (page - state.windowBehind)..(page + state.windowAhead)) {
                    if (index in 0 until items.itemCount) items.peek(index)?.let { put(index, it) }
                }
            }
            page to window
        }
            .distinctUntilChanged()
            .collect { settled ->
                if (settled == null) onAction(VideoFeedAction.LoadMoreSettled) else onAction(VideoFeedAction.PageSettled(settled.first, settled.second))
            }
    }

    // Landing on the load-more page asks for the next page; if the last attempt failed, try again once.
    val onLoadMorePage by remember(pagerState, items) { derivedStateOf { pagerState.settledPage >= items.itemCount } }
    LaunchedEffect(onLoadMorePage) {
        if (!onLoadMorePage || items.itemCount == 0) return@LaunchedEffect
        if (items.loadState.append is LoadState.Error) items.retry() else items[items.itemCount - 1]
    }

    val pageLoadFailed = items.loadState.run { refresh is LoadState.Error || append is LoadState.Error || prepend is LoadState.Error }
    VerticalPager(
        state = pagerState,
        beyondViewportPageCount = 1,
        userScrollEnabled = !isFullscreen,
        modifier = Modifier.fillMaxSize().testTag(VideoTestTags.PAGER),
    ) { page ->
        if (page >= items.itemCount) {
            LoadMorePage(append = items.loadState.append, onRetry = items::retry, modifier = Modifier.testTag(VideoTestTags.page(page)))
            return@VerticalPager
        }
        VideoPage(
            video = items[page], // also tells paging which page is in view, so it loads around it
            player = players[page],
            playbackState = state.playbackStates[page],
            isCurrent = page == state.currentIndex,
            isPlaying = state.isPlaying,
            pageLoadFailed = pageLoadFailed,
            showDetails = !isFullscreen,
            onTogglePlay = { onAction(VideoFeedAction.TogglePlayPause) },
            onRetry = { onAction(VideoFeedAction.Retry(page)) },
            onRetryPage = items::retry,
            modifier = Modifier.testTag(VideoTestTags.page(page)),
        )
    }
}
