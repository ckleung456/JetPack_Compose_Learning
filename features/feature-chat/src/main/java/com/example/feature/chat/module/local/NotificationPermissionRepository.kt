package com.example.feature.chat.module.local

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** The notification permission: whether it is needed and granted, and whether chat already asked for it. */
interface NotificationPermissionRepository {
    /** False below Android 13, where notifications need no runtime permission. */
    fun isRuntimePermission(): Boolean
    fun isGranted(): Boolean

    /**
     * Records that chat asks now, and returns whether this call was the first to do so. One atomic DataStore edit, so
     * two screens opening at once can't both ask.
     */
    suspend fun claimAsk(): Boolean
}

@Singleton
class NotificationPermissionRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dataStore: DataStore<Preferences>,
) : NotificationPermissionRepository {
    companion object {
        private val ASKED = booleanPreferencesKey("chat.notificationPermissionAsked")
    }

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
    override fun isRuntimePermission() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    override fun isGranted() = !isRuntimePermission() ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED

    override suspend fun claimAsk(): Boolean {
        var claimed = false
        dataStore.edit { prefs ->
            claimed = prefs[ASKED] != true
            prefs[ASKED] = true
        }
        return claimed
    }
}
