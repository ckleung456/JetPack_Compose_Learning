package com.example.feature.business

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.example.feature.business.module.domain.BusinessLocalRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * In-memory [DataStore] so the real [BusinessLocalRepository] can be used in plain JVM tests. Writes are applied
 * immediately and observers see them right away, with no background scope or file to clean up.
 */
class FakePreferencesDataStore : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    private val lock = Mutex()

    override val data: Flow<Preferences> = state

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        lock.withLock { transform(state.value).also { state.value = it } }
}

fun fakeBusinessLocalRepository(dataStore: DataStore<Preferences> = FakePreferencesDataStore()) = BusinessLocalRepository(dataStore)

/** The liked ids saved right now. */
fun BusinessLocalRepository.likedIdsNow(): Set<String> = runBlocking { businessLikedIds.first() }

/** Toggles a like from non-suspending test code (e.g. Compose UI tests). */
fun BusinessLocalRepository.toggleLikedNow(businessId: String): Boolean = runBlocking { toggleBusinessLiked(businessId) }
