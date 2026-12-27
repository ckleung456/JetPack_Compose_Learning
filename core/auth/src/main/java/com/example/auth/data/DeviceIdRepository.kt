package com.example.auth.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.auth.di.AuthSessionStore
import kotlinx.coroutines.flow.first
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A random id for this install, created once. The server keys sessions and push tokens by it, so one account can be
 * signed in on several devices. Not a hardware id: it resets on reinstall, which is what we want.
 *
 * It lives in the `auth_session` DataStore, which is left out of backups and device transfers
 * (res/xml/backup_rules.xml, data_extraction_rules.xml): two phones restored from one backup would otherwise share
 * an id, and signing in on one would sign the other out and take over its pushes. Older versions kept it in the app's
 * shared DataStore ([legacyStore]); it is moved from there the first time it is read.
 */
@Singleton
class DeviceIdRepository @Inject constructor(
    @AuthSessionStore private val dataStore: DataStore<Preferences>,
    private val legacyStore: DataStore<Preferences>,
) {
    private companion object {
        val DEVICE_ID = stringPreferencesKey("auth.deviceId")
    }

    @Volatile
    private var cached: String? = null

    suspend fun deviceId(): String {
        cached?.let { return it }
        dataStore.data.first()[DEVICE_ID]?.let { return it.also { id -> cached = id } }
        // Keep the id an older version created, so the session the server has for it stays this device's.
        val legacy = legacyStore.data.first()[DEVICE_ID]
        var id = ""
        dataStore.edit { prefs ->
            id = prefs[DEVICE_ID] ?: (legacy ?: UUID.randomUUID().toString()).also { prefs[DEVICE_ID] = it }
        }
        if (legacy != null) legacyStore.edit { it.remove(DEVICE_ID) }
        return id.also { cached = it }
    }
}
