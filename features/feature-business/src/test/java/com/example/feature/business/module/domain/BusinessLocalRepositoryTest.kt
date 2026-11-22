package com.example.feature.business.module.domain

import app.cash.turbine.test
import com.example.feature.business.FakeSharedPreferences
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import com.example.feature.business.model.domain.BusinessListState
import com.example.feature.business.model.domain.NearByBusinessesUi
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import org.junit.Assert.assertTrue
import org.junit.Test

class BusinessLocalRepositoryTest {

    private val prefs = FakeSharedPreferences()
    private val repository = BusinessLocalRepository(prefs)

    @Test
    fun `starts empty when nothing is saved`() {
        assertEquals(emptySet<String>(), repository.businessLikedIds.value)
    }

    @Test
    fun `toggle returns the new liked state`() {
        assertTrue(repository.toggleBusinessLiked("a"))
        assertFalse(repository.toggleBusinessLiked("a"))
    }

    @Test
    fun `toggle only affects the given id`() {
        repository.toggleBusinessLiked("a")
        repository.toggleBusinessLiked("b")
        repository.toggleBusinessLiked("a")

        assertEquals(setOf("b"), repository.businessLikedIds.value)
    }

    @Test
    fun `likes are saved and restored by a new repository`() {
        repository.toggleBusinessLiked("a")
        repository.toggleBusinessLiked("b")

        assertEquals(setOf("a", "b"), BusinessLocalRepository(prefs).businessLikedIds.value)
    }

    @Test
    fun `clear removes all likes from memory and preferences`() {
        repository.toggleBusinessLiked("a")

        repository.clear()

        assertEquals(emptySet<String>(), repository.businessLikedIds.value)
        assertEquals(emptySet<String>(), BusinessLocalRepository(prefs).businessLikedIds.value)
    }

    @Test
    fun `observers receive every change`() = runTest {
        repository.businessLikedIds.test {
            assertEquals(emptySet<String>(), awaitItem())
            repository.toggleBusinessLiked("a")
            assertEquals(setOf("a"), awaitItem())
            repository.toggleBusinessLiked("a")
            assertEquals(emptySet<String>(), awaitItem())
        }
    }

    @Test
    fun `starts at the default address with no results`() {
        assertEquals(BusinessListState.DEFAULT_ADDRESS, repository.address.value)
        assertNull(repository.resultsFor(BusinessListState.DEFAULT_ADDRESS))
    }

    @Test
    fun `results are returned only for the address they were saved under`() {
        val results = NearByBusinessesUi(pizza = persistentListOf(), beer = persistentListOf(), failedCategories = persistentSetOf())
        repository.put("SF", results)

        assertEquals(results, repository.resultsFor("SF"))
        assertNull(repository.resultsFor("LA"))

        repository.put("LA", results)
        assertNull("only the latest search is kept", repository.resultsFor("SF"))
    }

    @Test
    fun `the address and results are in memory only, likes survive a new repository`() {
        repository.toggleBusinessLiked("a")
        repository.setAddress("SF")

        val restored = BusinessLocalRepository(prefs)

        assertEquals(setOf("a"), restored.businessLikedIds.value)
        assertEquals(BusinessListState.DEFAULT_ADDRESS, restored.address.value)
    }
}
