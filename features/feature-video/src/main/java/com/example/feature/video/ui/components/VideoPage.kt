package com.example.feature.video.ui.components

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.ContentFrame
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import coil3.compose.AsyncImage
import com.example.feature.video.R
import com.example.feature.video.model.domain.ItemPlaybackState
import com.example.feature.video.model.domain.Video

/**
 * One full-screen page of the feed. Tapping plays or pauses.
 *
 * @param video `null` while the page's data is still loading (a paging placeholder).
 * @param player the player bound to this page by the engine, or `null` to show only the thumbnail.
 * @param pageLoadFailed loading the page's data failed; shows Retry instead of a spinner.
 * @param showDetails show the title overlay (hidden in fullscreen landscape).
 */
@Composable
fun VideoPage(
    video: Video?,
    player: Player?,
    playbackState: ItemPlaybackState?,
    isCurrent: Boolean,
    isPlaying: Boolean,
    pageLoadFailed: Boolean,
    showDetails: Boolean,
    onTogglePlay: () -> Unit,
    onRetry: () -> Unit,
    onRetryPage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val toggleLabel = stringResource(R.string.video_toggle_play)
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                enabled = video != null,
                onClickLabel = toggleLabel,
                role = Role.Button,
                interactionSource = null,
                indication = null,
                onClick = onTogglePlay,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (video == null) {
            if (pageLoadFailed) {
                ErrorMessage(message = stringResource(R.string.video_page_error), onRetry = onRetryPage)
            } else {
                CircularProgressIndicator(color = Color.White)
            }
            return@Box
        }

        if (player != null) {
            VideoSurface(player = player, video = video)
        } else {
            VideoThumbnail(video = video)
        }

        when {
            playbackState is ItemPlaybackState.Error ->
                ErrorMessage(message = stringResource(R.string.video_play_error), onRetry = onRetry, modifier = Modifier.testTag(VideoTestTags.ITEM_ERROR))
            isCurrent && !isPlaying -> Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = stringResource(R.string.video_play),
                tint = Color.White,
                modifier = Modifier
                    .size(88.dp)
                    .alpha(0.85f)
                    .testTag(VideoTestTags.PLAY_ICON),
            )
            isCurrent && playbackState == ItemPlaybackState.Buffering ->
                CircularProgressIndicator(color = Color.White, modifier = Modifier.testTag(VideoTestTags.BUFFERING))
        }

        if (showDetails) {
            VideoDetails(video = video, modifier = Modifier.align(Alignment.BottomStart))
        }
    }
}

/** The video, fitted to the screen (letterboxed when it is landscape), with the thumbnail shown until the first frame renders. */
@OptIn(UnstableApi::class)
@Composable
private fun VideoSurface(player: Player, video: Video) {
    ContentFrame(
        player = player,
        modifier = Modifier.fillMaxSize(),
        // A TextureView moves and clips correctly inside the pager while swiping.
        surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
        contentScale = ContentScale.Fit,
        keepContentOnReset = false,
        shutter = { VideoThumbnail(video = video) },
    )
}

@Composable
private fun VideoThumbnail(video: Video, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
        if (video.thumbnailUrl != null) {
            AsyncImage(
                model = video.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun VideoDetails(video: Video, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
            .padding(start = 16.dp, end = 16.dp, top = 32.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text = video.author, color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text(text = video.title, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            text = video.description,
            color = Color.White.copy(alpha = 0.85f),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun ErrorMessage(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(imageVector = Icons.Filled.ErrorOutline, contentDescription = null, tint = Color.White, modifier = Modifier.size(48.dp))
        Text(text = message, color = Color.White, style = MaterialTheme.typography.bodyLarge)
        Button(onClick = onRetry) { Text(stringResource(R.string.video_retry)) }
    }
}
