package com.example.auth.data

import android.util.Base64
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.auth.di.AuthSessionStore
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The session in its own DataStore file (`auth_session`), as one AES-GCM encrypted blob ([SessionCipher]). Kept apart
 * from the app's general preferences so it can be wiped on its own, and so nothing else in the app reads it by
 * accident.
 *
 * Read only when the process starts (to restore a session after process death) and when refreshing; while the app
 * runs, the access token is served from memory by [com.example.auth.session.SessionManager].
 */
@Singleton
class EncryptedSessionLocalRepository @Inject constructor(
    @AuthSessionStore private val dataStore: DataStore<Preferences>,
    private val cipher: SessionCipher,
) : SessionLocalRepository {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun read(): StoredSession? {
        val sealed = try {
            dataStore.data.first()[SESSION] ?: return null
        } catch (e: IOException) {
            Log.w(TAG, "Session store unreadable", e)
            return null
        }
        return try {
            json.decodeFromString(StoredSession.serializer(), cipher.decrypt(Base64.decode(sealed, Base64.NO_WRAP)).decodeToString())
        } catch (e: Exception) {
            // Key invalidated (e.g. data restored onto another device) or data corrupt: the session is unrecoverable,
            // so forget it and let the user sign in again.
            Log.w(TAG, "Stored session can't be decrypted; clearing it", e)
            clear()
            null
        }
    }

    override suspend fun write(session: StoredSession) {
        val plain = json.encodeToString(StoredSession.serializer(), session).encodeToByteArray()
        val sealed = Base64.encodeToString(cipher.encrypt(plain), Base64.NO_WRAP)
        dataStore.edit { it[SESSION] = sealed }
    }

    override suspend fun clear() {
        dataStore.edit { it.remove(SESSION) }
    }

    private companion object {
        const val TAG = "SessionStore"
        val SESSION = stringPreferencesKey("session.v1")
    }
}
