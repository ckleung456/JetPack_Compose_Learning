package com.example.auth.mode

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/** Stores the [AppMode]. Changing it runs the [ModeChangeHook]s; the session itself is handled by the use cases. */
interface ServerModeRepository : AppModeProvider {
    suspend fun current(): AppMode

    /** Saves [mode]. Hooks run when it changes between LOCAL and SERVER (not from UNSET). */
    suspend fun setMode(mode: AppMode)
}

@Singleton
class ServerModeRepositoryImpl @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val hooks: Provider<Set<@JvmSuppressWildcards ModeChangeHook>>, // A Provider: hooks depend on classes that may depend on this one.
) : ServerModeRepository {
    companion object {
        private const val TAG = "ServerModeRepository"
        private val KEY = stringPreferencesKey("app.serverMode")
    }

    private val mutex = Mutex()

    override val mode: Flow<AppMode> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { prefs ->
            prefs[KEY]?.let { name -> AppMode.entries.firstOrNull { it.name == name } }
                ?: AppMode.UNSET
        }
        .distinctUntilChanged()

    override suspend fun current(): AppMode = mode.first()

    override suspend fun setMode(mode: AppMode) = mutex.withLock {
        val from = current()
        if (from == mode) return@withLock
        dataStore.edit { it[KEY] = mode.name }
        if (from == AppMode.UNSET || mode == AppMode.UNSET) return@withLock
        for (hook in hooks.get()) {
            try {
                hook.onModeChanged(from, mode)
            } catch (e: Exception) {
                Log.w(TAG, "Mode change cleanup failed", e)
            }
        }
    }
}
