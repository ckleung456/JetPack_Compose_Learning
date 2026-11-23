package com.example.feature.business.module.domain

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.example.feature.business.model.domain.BusinessListState
import com.example.feature.business.model.domain.NearByBusinessesUi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local Business state, shared by the screen, the detail screen and [com.example.feature.business.api.BusinessQueries]:
 * - liked business ids, saved in [DataStore];
 * - the address last searched and the results loaded for it, in memory.
 *
 * Use cases write it (the search records its address and results) and BusinessQueries reads it; ViewModels
 * never touch it. Another module (or a system agent) therefore sees what the user sees without opening the
 * screen or fetching twice.
 */
@Singleton
class BusinessLocalRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>
) {
    companion object {
        val BUSINESS_LIKED_IDS = stringSetPreferencesKey("businessLikedIds")
    }

    val businessLikedIds: Flow<Set<String>> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { prefs -> prefs[BUSINESS_LIKED_IDS].orEmpty() }
        .distinctUntilChanged()

    private val _address = MutableStateFlow(BusinessListState.DEFAULT_ADDRESS)
    val address: StateFlow<String> = _address.asStateFlow()

    private val results = MutableStateFlow<Pair<String, NearByBusinessesUi>?>(null)

    suspend fun toggleBusinessLiked(businessId: String): Boolean {
        val updated = dataStore.edit { prefs ->
            val ids = prefs[BUSINESS_LIKED_IDS].orEmpty()
            prefs[BUSINESS_LIKED_IDS] = if (businessId in ids) ids - businessId else ids + businessId
        }
        return businessId in updated[BUSINESS_LIKED_IDS].orEmpty()
    }

    suspend fun clear() {
        dataStore.edit { prefs ->
            prefs.remove(BUSINESS_LIKED_IDS)
        }
    }

    fun setAddress(address: String) {
        _address.value = address
    }

    /** Remembers [businesses] as the results for [address]. */
    fun put(address: String, businesses: NearByBusinessesUi) {
        results.update { address to businesses }
    }

    /** The results loaded for [address], or `null` if the last load was for another address (or none happened). */
    fun resultsFor(address: String): NearByBusinessesUi? =
        results.value?.takeIf { it.first == address }?.second
}
