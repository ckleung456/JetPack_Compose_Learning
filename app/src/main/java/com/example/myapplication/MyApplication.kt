package com.example.myapplication

import android.app.Application
import android.os.Build
import android.os.Process
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.example.feature.auth.module.push.DeviceRegistrar
import com.example.feature.chat.module.network.ChatConnectionManager
import com.example.push.PushManager
import dagger.hilt.android.HiltAndroidApp
import java.io.File
import javax.inject.Inject

@HiltAndroidApp
class MyApplication : Application(), Configuration.Provider {

    @Inject
    lateinit var pushManager: PushManager
    @Inject
    lateinit var chatConnectionManager: ChatConnectionManager
    @Inject
    lateinit var deviceRegistrar: DeviceRegistrar
    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    /** WorkManager builds workers through Hilt (chat's background retry of pending joins and leaves). */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        // JPush runs part of itself in a ":pushcore" process, which also creates this Application. Only the main
        // process may open the chat socket or start push.
        if (!isMainProcess()) return
        // Picks FCM, HMS or JPush for this device and fetches its token.
        pushManager.start()
        // Keeps the chat socket open while the app is visible; pushes cover the rest.
        chatConnectionManager.start()
        // Sends the push token to the server (PUT /v1/devices) whenever someone is signed in.
        deviceRegistrar.start()
    }

    private fun isMainProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            getProcessName()
        } else {
            runCatching {
                File("/proc/${Process.myPid()}/cmdline").readText().trimEnd(Char(0))
            }.getOrNull()
        }
        // If the name can't be read, behave as before rather than turning chat off.
        return name == null || name == packageName
    }
}
