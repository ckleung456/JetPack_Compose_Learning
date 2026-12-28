package com.example.feature.auth.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.feature.auth.R
import com.example.feature.auth.model.domain.ConnectionBanner
import com.example.feature.auth.model.domain.tests.AuthTestTags

private const val RETRY_TAG = "retry"

@Composable
fun ConnectionBannerView(
    banner: ConnectionBanner,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val message = stringResource(R.string.connection_banner_message)
    val retry = stringResource(R.string.connection_banner_retry)
    val connecting = stringResource(R.string.connection_banner_connecting)
    val linkStyle = TextLinkStyles(
        SpanStyle(
            fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline
        )
    )
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = modifier
            .fillMaxWidth()
            .testTag(AuthTestTags.CONNECTION_BANNER)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            modifier = Modifier
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Filled.CloudOff, contentDescription = null)
            Text(
                text = buildAnnotatedString {
                    append(message)
                    append(" ")
                    if (banner == ConnectionBanner.RETRYING) {
                        append(connecting)
                    } else {
                        withLink(
                            LinkAnnotation.Clickable(
                                tag = RETRY_TAG, styles = linkStyle
                            ) { onRetry() }) {
                            append(retry)
                        }
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Preview
@Composable
private fun ConnectionBannerPreview() {
    MaterialTheme { ConnectionBannerView(ConnectionBanner.SHOWN, onRetry = {}) }
}
