package com.example.feature.business.module.domain

import android.content.SharedPreferences
import androidx.core.content.edit
import com.example.feature.business.model.domain.BusinessListState
import com.example.feature.business.model.domain.NearByBusinessesUi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local Business state, shared by the screen, the detail screen and [com.example.feature.business.api.BusinessQueries]:
 * - liked business ids, saved in [SharedPreferences];
 * - the address last searched and the results loaded for it, in memory.
 *
 * Use cases write it (the search records its address and results) and BusinessQueries reads it; ViewModels
 * never touch it. Another module (or a system agent) therefore sees what the user sees without opening the
 * screen or fetching twice.
 */
@Singleton
class BusinessLocalRepository @Inject constructor(
    private val prefs: SharedPreferences
) {
    companion object {
        private const val BUSINESS_LIKED_IDS = "businessLikedIds"
    }

    private val _businessLikedIds = MutableStateFlow(prefs.getStringSet(BUSINESS_LIKED_IDS, emptySet()).orEmpty().toSet())
    val businessLikedIds = _businessLikedIds.asStateFlow()

    private val _address = MutableStateFlow(BusinessListState.DEFAULT_ADDRESS)
    val address: StateFlow<String> = _address.asStateFlow()

    private val results = MutableStateFlow<Pair<String, NearByBusinessesUi>?>(null)

    fun toggleBusinessLiked(businessId: String): Boolean {
        val updated = _businessLikedIds.updateAndGet { ids -> if (businessId in ids) ids - businessId else ids + businessId }
        prefs.edit { putStringSet(BUSINESS_LIKED_IDS, updated) }
        return businessId in updated
    }

    fun clear() {
        _businessLikedIds.value = emptySet()
        prefs.edit { putStringSet(BUSINESS_LIKED_IDS, _businessLikedIds.value) }
    }

    fun setAddress(address: String) {
        _address.value = address
    }

    /** Remembers [businesses] as the results for [address]. */
    fun put(address: String, businesses: NearByBusinessesUi) {
        results.update { address to businesses }
    }

    /** The results loaded for [address], or `null` if the last load was for another address (or none happened). */
    fun resultsFor(address: String): NearByBusinessesUi? = results.value?.takeIf { it.first == address }?.second
}
