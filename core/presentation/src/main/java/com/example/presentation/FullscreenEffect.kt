package com.example.presentation

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** Hides the system bars and the app's own chrome while [enabled]; restores them when it ends or leaves. */
@Composable
fun FullscreenEffect(enabled: Boolean) {
    val immersiveMode = LocalImmersiveMode.current
    val view = LocalView.current
    DisposableEffect(enabled, view) {
        immersiveMode.isImmersive = enabled
        val controller = view.context.findActivity()?.window?.let { WindowCompat.getInsetsController(it, view) }
        if (enabled) {
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            immersiveMode.isImmersive = false
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}