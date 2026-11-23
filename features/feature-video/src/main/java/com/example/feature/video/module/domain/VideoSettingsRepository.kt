package com.example.feature.video.module.domain

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.feature.video.model.domain.PlaybackEngineType
import com.example.feature.video.model.domain.VideoSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject

/** The video feed's saved settings. The feed's toggle, its settings sheet and the assistant all write here. */
interface VideoSettingsRepository {
    val settings: Flow<VideoSettings>
    suspend fun setAutoplay(enabled: Boolean)
    suspend fun setEngine(engine: PlaybackEngineType)
}

class VideoSettingsRepositoryImpl @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) : VideoSettingsRepository {

    override val settings: Flow<VideoSettings> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e } // unreadable file -> defaults
        .map { prefs ->
            VideoSettings(
                autoplay = prefs[AUTOPLAY] ?: VideoSettings().autoplay,
                engine = prefs[ENGINE]?.let { name -> PlaybackEngineType.entries.firstOrNull { it.name == name } }
                    ?: VideoSettings().engine,
            )
        }
        .distinctUntilChanged()

    override suspend fun setAutoplay(enabled: Boolean) {
        dataStore.edit { it[AUTOPLAY] = enabled }
    }

    override suspend fun setEngine(engine: PlaybackEngineType) {
        dataStore.edit { it[ENGINE] = engine.name }
    }

    private companion object {
        val AUTOPLAY = booleanPreferencesKey("autoplay")
        val ENGINE = stringPreferencesKey("playback_engine")
    }
}
