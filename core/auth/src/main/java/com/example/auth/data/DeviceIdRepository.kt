package com.example.auth.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A random id for this install, created once. The server keys sessions and push tokens by it, so one account can be
 * signed in on several devices. Not a hardware id: it resets on reinstall, which is what we want.
 */
@Singleton
class DeviceIdRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private companion object {
        val DEVICE_ID = stringPreferencesKey("auth.deviceId")
    }

    @Volatile
    private var cached: String? = null

    suspend fun deviceId(): String {
        cached?.let { return it }
        dataStore.data.first()[DEVICE_ID]?.let { return it.also { id -> cached = id } }
        var id = ""
        dataStore.edit { prefs ->
            id = prefs[DEVICE_ID] ?: UUID.randomUUID().toString().also { prefs[DEVICE_ID] = it }
        }
        return id.also { cached = it }
    }
}
