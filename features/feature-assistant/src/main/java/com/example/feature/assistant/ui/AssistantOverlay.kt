package com.example.feature.assistant.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.feature.assistant.R
import com.example.feature.assistant.model.AssistantAction
import com.example.feature.assistant.model.AssistantState
import com.example.feature.assistant.ui.components.AssistantChatPanel
import com.example.feature.assistant.ui.components.AssistantTestTags
import com.example.feature.assistant.ui.viewmodel.AssistantViewModel

/**
 * The app-wide assistant: a floating chat button at the bottom end that opens the chat box in its place.
 * Place it over the screen content; it only takes touches on the button and the box.
 */
@Composable
fun AssistantOverlay(
    modifier: Modifier = Modifier,
    onOpenChange: (isOpen: Boolean) -> Unit = {},
    viewModel: AssistantViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // Lets the shell move other floating buttons out of the chat box's way.
    val currentOnOpenChange by rememberUpdatedState(onOpenChange)
    LaunchedEffect(state.isOpen) { currentOnOpenChange(state.isOpen) }
    AssistantOverlayContent(state = state, onAction = viewModel::onAction, modifier = modifier)
}

/** Share of the overlay's height the chat box takes when the keyboard is hidden. */
private const val PANEL_HEIGHT_FRACTION = 0.7f

/** The box never gets shorter than this; past that point it moves up instead of shrinking further. */
private val MIN_PANEL_HEIGHT = 160.dp

@Composable
fun AssistantOverlayContent(
    state: AssistantState,
    onAction: (AssistantAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The outer box is the full overlay area; the inner one excludes the keyboard. The chat box keeps its top edge
    // where it is without the keyboard and only its bottom follows the keyboard, so it stays above the keyboard
    // without jumping up the screen.
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val fullHeight = maxHeight
        BoxWithConstraints(modifier = Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.BottomEnd) {
            val panelTop = fullHeight * (1 - PANEL_HEIGHT_FRACTION)
            val panelHeight = (maxHeight - panelTop).coerceAtLeast(MIN_PANEL_HEIGHT).coerceAtMost(maxHeight)
            AnimatedVisibility(
                visible = state.isOpen,
                enter = fadeIn() + slideInVertically { it / 4 },
                exit = fadeOut() + slideOutVertically { it / 4 },
            ) {
                AssistantChatPanel(
                    state = state,
                    onAction = onAction,
                    modifier = Modifier.height(panelHeight),
                )
            }
            AnimatedVisibility(visible = !state.isOpen, enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                FloatingActionButton(
                    onClick = { onAction(AssistantAction.OnFabClick) },
                    modifier = Modifier.testTag(AssistantTestTags.FAB),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Chat, contentDescription = stringResource(R.string.assistant_open))
                }
            }
        }
    }
}
