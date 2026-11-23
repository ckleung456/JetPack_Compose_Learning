package com.example.feature.video.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import com.example.feature.video.R

/**
 * The page after the last loaded video: a spinner while the next page loads, Retry if it failed, or a note that the
 * feed has ended.
 *
 * @param append the feed's append load state.
 */
@Composable
fun LoadMorePage(
    append: LoadState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        when {
            append is LoadState.Error -> ErrorMessage(
                message = stringResource(R.string.video_load_more_error),
                onRetry = onRetry,
                modifier = Modifier.testTag(VideoTestTags.LOAD_MORE_ERROR),
            )
            append.endOfPaginationReached -> Text(
                text = stringResource(R.string.video_end_of_feed),
                color = Color.White,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.testTag(VideoTestTags.END_OF_FEED),
            )
            // Loading, or about to: the last video's page asked for more when it came into view.
            else -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.testTag(VideoTestTags.LOAD_MORE),
            ) {
                CircularProgressIndicator(color = Color.White)
                Text(text = stringResource(R.string.video_load_more), color = Color.White, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
