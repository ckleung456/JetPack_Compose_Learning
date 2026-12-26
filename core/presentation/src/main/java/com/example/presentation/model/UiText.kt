package com.example.presentation.model

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.stringResource

/** Text for the UI that is either a string resource (localizable) or a dynamic value. Keeps Context out of ViewModels. */
@Immutable
sealed interface UiText {
    data class DynamicString(val value: String) : UiText

    class StringResource(@StringRes val id: Int, vararg val args: Any) : UiText {
        override fun equals(other: Any?) =
            other is StringResource && id == other.id && args.contentEquals(other.args)

        override fun hashCode() = 31 * id + args.contentHashCode()
    }

    @Composable
    fun asString(): String = when (this) {
        is DynamicString -> value
        is StringResource -> stringResource(id, *args)
    }

    fun asString(context: Context): String = when (this) {
        is DynamicString -> value
        is StringResource -> context.getString(id, *args)
    }
}
