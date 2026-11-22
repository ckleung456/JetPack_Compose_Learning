package com.example.presentation.model

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.example.domain.assistant.AssistantMessage

/** The text of an assistant message, resolving string resources with their arguments. */
@Composable
fun AssistantMessage.asString(): String = when (this) {
    is AssistantMessage.Resource -> stringResource(resId, *args.toTypedArray())
    is AssistantMessage.Text -> value
}

fun AssistantMessage.asString(context: Context): String = when (this) {
    is AssistantMessage.Resource -> context.getString(resId, *args.toTypedArray())
    is AssistantMessage.Text -> value
}
