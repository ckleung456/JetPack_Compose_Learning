package com.example.feature.chat.module.local

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** This install's own chat identity, used without the server: a random id, and the name chosen on first use. */
data class LocalChatProfile(val userId: String, val displayName: String?)

/** The chat identity without the server (no account), in the app's shared DataStore. */
@Singleton
class LocalChatProfileRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    /** Creates the id on first collection. */
    val profile: Flow<LocalChatProfile> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { prefs ->
            val id = prefs[USER_ID] ?: ensureUserId()
            LocalChatProfile(userId = id, displayName = prefs[DISPLAY_NAME]?.takeIf { it.isNotBlank() })
        }
        .distinctUntilChanged()

    suspend fun setDisplayName(name: String) {
        dataStore.edit { it[DISPLAY_NAME] = name.trim() }
    }

    private suspend fun ensureUserId(): String {
        var id = ""
        dataStore.edit { prefs -> id = prefs[USER_ID] ?: UUID.randomUUID().toString().also { prefs[USER_ID] = it } }
        return id
    }

    private companion object {
        // The keys used before sign in existed, so an earlier install keeps its id and name.
        val USER_ID = stringPreferencesKey("chat.userId")
        val DISPLAY_NAME = stringPreferencesKey("chat.displayName")
    }
}
