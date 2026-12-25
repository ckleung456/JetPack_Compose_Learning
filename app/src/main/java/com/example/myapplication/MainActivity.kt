package com.example.myapplication

import android.content.Intent
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.example.feature.chat.api.ChatDeepLink
import com.example.myapplication.module.navigation.AppRoot
import com.example.myapplication.ui.theme.MyApplicationTheme
import com.example.myapplication.viewmodel.AppShellViewModel
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : FragmentActivity() { // A FragmentActivity (still a ComponentActivity) because the fingerprint prompt needs one.

    private val shellViewModel: AppShellViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleDeepLink(intent)
        setContent {
            MyApplicationTheme {
                AppRoot(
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

    private fun handleDeepLink(intent: Intent?) {
        shellViewModel.onChatNotificationOpened(intent?.getStringExtra(ChatDeepLink.EXTRA_ROOM_ID))
    }
}
