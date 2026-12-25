package com.example.feature.video.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.feature.video.R
import com.example.feature.video.model.domain.PlaybackEngineType

/** The bar over the feed: active engine, the autoplay toggle and the settings button. */
@Composable
fun VideoTopControls(
    autoplayEnabled: Boolean,
    engineType: PlaybackEngineType,
    isOnline: Boolean,
    onToggleAutoplay: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent)))
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(engineType.chipLabel()),
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .background(Color.White.copy(alpha = 0.18f), RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .testTag(VideoTestTags.ENGINE_CHIP),
            )
            Spacer(Modifier.weight(1f))
            AutoplayToggleButton(enabled = autoplayEnabled, onToggle = onToggleAutoplay)
            IconButton(onClick = onOpenSettings, modifier = Modifier.testTag(VideoTestTags.SETTINGS_BUTTON)) {
                Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.video_settings), tint = Color.White)
            }
        }
        if (!isOnline) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .padding(top = 4.dp)
                    .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .testTag(VideoTestTags.OFFLINE),
            ) {
                Icon(Icons.Outlined.WifiOff, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onErrorContainer)
                Text(stringResource(R.string.video_offline), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}

/** On-screen autoplay switch. Writes the same saved setting as the settings sheet and the assistant. */
@Composable
fun AutoplayToggleButton(enabled: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    FilterChip(
        selected = enabled,
        onClick = onToggle,
        label = { Text(stringResource(R.string.video_autoplay)) },
        leadingIcon = {
            Icon(
                imageVector = if (enabled) Icons.Filled.PlayCircle else Icons.Outlined.PauseCircle,
                contentDescription = null,
                modifier = Modifier.size(FilterChipDefaults.IconSize),
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = Color.Black.copy(alpha = 0.3f),
            labelColor = Color.White,
            iconColor = Color.White,
        ),
        modifier = modifier.testTag(VideoTestTags.AUTOPLAY_TOGGLE),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoSettingsSheet(
    autoplayEnabled: Boolean,
    engineType: PlaybackEngineType,
    onAutoplayChange: (Boolean) -> Unit,
    onEngineSelect: (PlaybackEngineType) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag(VideoTestTags.SETTINGS_SHEET),
    ) {
        Column(modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
            Text(stringResource(R.string.video_settings), style = MaterialTheme.typography.titleLarge)
            VideoSettingsContent(autoplayEnabled, engineType, onAutoplayChange, onEngineSelect)
        }
    }
}

/** The video settings controls, shared by the feed's sheet and Settings › Videos. */
@Composable
fun VideoSettingsContent(
    autoplayEnabled: Boolean,
    engineType: PlaybackEngineType,
    onAutoplayChange: (Boolean) -> Unit,
    onEngineSelect: (PlaybackEngineType) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp)
                .toggleable(value = autoplayEnabled, role = Role.Switch, onValueChange = onAutoplayChange)
                .testTag(VideoTestTags.SETTINGS_AUTOPLAY_SWITCH),
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.video_settings_autoplay), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.video_settings_autoplay_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = autoplayEnabled, onCheckedChange = null)
        }
        HorizontalDivider()
        Text(
            stringResource(R.string.video_settings_engine),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
        )
        Column(Modifier.selectableGroup()) {
            PlaybackEngineType.entries.forEach { type ->
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(selected = type == engineType, role = Role.RadioButton, onClick = { onEngineSelect(type) })
                        .padding(vertical = 8.dp)
                        .testTag(VideoTestTags.ENGINE_OPTION_PREFIX + type.name),
                ) {
                    RadioButton(selected = type == engineType, onClick = null)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(stringResource(type.title()), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(type.description()),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private fun PlaybackEngineType.chipLabel(): Int = when (this) {
    PlaybackEngineType.PRELOAD_MANAGER -> R.string.video_engine_chip_preload
    PlaybackEngineType.PLAYER_POOL -> R.string.video_engine_chip_pool
}

private fun PlaybackEngineType.title(): Int = when (this) {
    PlaybackEngineType.PRELOAD_MANAGER -> R.string.video_engine_preload_title
    PlaybackEngineType.PLAYER_POOL -> R.string.video_engine_pool_title
}

private fun PlaybackEngineType.description(): Int = when (this) {
    PlaybackEngineType.PRELOAD_MANAGER -> R.string.video_engine_preload_description
    PlaybackEngineType.PLAYER_POOL -> R.string.video_engine_pool_description
}
