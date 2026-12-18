package com.example.myapplication

import android.app.Application
import android.os.Build
import android.os.Process
import com.example.feature.chat.module.network.ChatConnectionManager
import com.example.push.PushManager
import dagger.hilt.android.HiltAndroidApp
import java.io.File
import javax.inject.Inject

@HiltAndroidApp
class MyApplication : Application() {

    @Inject lateinit var pushManager: PushManager
    @Inject lateinit var chatConnectionManager: ChatConnectionManager

    override fun onCreate() {
        super.onCreate()
        // JPush runs part of itself in a ":pushcore" process, which also creates this Application. Only the main
        // process may open the chat socket or start push.
        if (!isMainProcess()) return
        // Picks FCM, HMS or JPush for this device and fetches its token.
        pushManager.start()
        // Keeps the chat socket open while the app is visible; pushes cover the rest.
        chatConnectionManager.start()
    }

    private fun isMainProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            getProcessName()
        } else {
            runCatching { File("/proc/${Process.myPid()}/cmdline").readText().trimEnd(Char(0)) }.getOrNull()
        }
        // If the name can't be read, behave as before rather than turning chat off.
        return name == null || name == packageName
    }
}
