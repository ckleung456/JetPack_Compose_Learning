package com.example.feature.chat.module.local

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.feature.chat.model.domain.ChatProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** This install's chat identity, in the app's shared DataStore. */
@Singleton
class ChatProfileRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    /** Emits once a user id exists, creating it on first collection. */
    val profile: Flow<ChatProfile> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { prefs ->
            val id = prefs[USER_ID] ?: ensureUserId()
            ChatProfile(userId = id, displayName = prefs[DISPLAY_NAME]?.takeIf { it.isNotBlank() })
        }
        .distinctUntilChanged()

    suspend fun current(): ChatProfile = profile.first()

    suspend fun setDisplayName(name: String) {
        dataStore.edit { it[DISPLAY_NAME] = name.trim() }
    }

    private suspend fun ensureUserId(): String {
        var id = ""
        dataStore.edit { prefs -> id = prefs[USER_ID] ?: UUID.randomUUID().toString().also { prefs[USER_ID] = it } }
        return id
    }

    companion object {
        const val MAX_NAME_LENGTH = 24
        private val USER_ID = stringPreferencesKey("chat.userId")
        private val DISPLAY_NAME = stringPreferencesKey("chat.displayName")
    }
}
