package com.example.myapplication

import android.app.Application
import com.example.feature.chat.module.network.ChatConnectionManager
import com.example.push.PushManager
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class MyApplication : Application() {

    @Inject lateinit var pushManager: PushManager
    @Inject lateinit var chatConnectionManager: ChatConnectionManager

    override fun onCreate() {
        super.onCreate()
        // Picks FCM or HMS for this device and fetches its token.
        pushManager.start()
        // Keeps the chat socket open while the app is visible; pushes cover the rest.
        chatConnectionManager.start()
    }
}
