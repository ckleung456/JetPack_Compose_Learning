package com.example.myapplication

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import com.example.feature.chat.api.ChatDeepLink
import com.example.myapplication.module.navigation.AppFeatureNavigation
import com.example.myapplication.ui.theme.MyApplicationTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    /** A chat room to open, from a tapped chat notification. Cleared once the shell has navigated. */
    private val pendingChatRoomId = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // On recreation the back stack is restored instead; the original intent was already handled.
        if (savedInstanceState == null) handleChatDeepLink(intent)
        setContent {
            MyApplicationTheme {
                AppFeatureNavigation(
                    modifier = Modifier.fillMaxSize(),
                    pendingChatRoomId = pendingChatRoomId.value,
                    onChatDeepLinkHandled = { pendingChatRoomId.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleChatDeepLink(intent)
    }

    private fun handleChatDeepLink(intent: Intent?) {
        intent?.getStringExtra(ChatDeepLink.EXTRA_ROOM_ID)?.let { pendingChatRoomId.value = it }
    }
}
