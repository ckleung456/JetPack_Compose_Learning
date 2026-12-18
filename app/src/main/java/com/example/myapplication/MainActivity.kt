package com.example.myapplication

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.example.feature.chat.api.ChatDeepLink
import com.example.myapplication.module.navigation.AppFeatureNavigation
import com.example.myapplication.ui.theme.MyApplicationTheme
import com.example.myapplication.viewmodel.AppShellViewModel
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val shellViewModel: AppShellViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // On recreation the back stack is restored instead; the original intent was already handled.
        if (savedInstanceState == null) handleDeepLink(intent)
        setContent {
            MyApplicationTheme {
                AppFeatureNavigation(
                    modifier = Modifier.fillMaxSize(),
                    shellViewModel = shellViewModel,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleDeepLink(intent)
    }

    /** Reads the deep link off the intent; [AppShellViewModel] decides where it leads. */
    private fun handleDeepLink(intent: Intent?) {
        shellViewModel.onChatNotificationOpened(intent?.getStringExtra(ChatDeepLink.EXTRA_ROOM_ID))
    }
}
