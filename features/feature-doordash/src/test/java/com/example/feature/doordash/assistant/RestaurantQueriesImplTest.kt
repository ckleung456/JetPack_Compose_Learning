package com.example.feature.doordash.assistant

import com.example.domain.Result
import com.example.feature.doordash.FakeDoorDashAPIs
import com.example.feature.doordash.FakeLikedDao
import com.example.feature.doordash.api.RestaurantSummary
import com.example.feature.doordash.model.domain.DoordashDefaults
import com.example.feature.doordash.model.domain.LikedStatus
import com.example.feature.doordash.module.domain.DoordashDbRepository
import com.example.feature.doordash.restaurant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class RestaurantQueriesImplTest {
    private val apis = FakeDoorDashAPIs(restaurants = listOf(restaurant(2), restaurant(1), restaurant(10)))
    private val local = DoordashDbRepository(FakeLikedDao())
    private val queries = RestaurantQueriesImpl(apis, local)

    private suspend fun find(query: String = "") = (queries.findRestaurants(query) as Result.Success<List<RestaurantSummary>>).data

    @Test
    fun `searches at the screen's location, filters by name and sorts`() = runTest {
        assertEquals(listOf("Restaurant 1", "Restaurant 10", "Restaurant 2"), find().map { it.name })
        assertEquals(listOf("Restaurant 1", "Restaurant 10"), find("restaurant 1").map { it.name })
        assertEquals(DoordashDefaults.LAT, apis.nearByRequests.first()[0])
        assertEquals(DoordashDefaults.LNG, apis.nearByRequests.first()[1])
    }

    @Test
    fun `reports fresh like statuses`() = runTest {
        local.saveLikedStatus(restaurantId = 2, likedStatus = LikedStatus.LIKED)
        assertEquals(listOf(false, false, true), find().map { it.isLiked })
        local.saveLikedStatus(restaurantId = 2, likedStatus = LikedStatus.UN_LIKED)
        assertTrue(find().none { it.isLiked })
    }

    @Test
    fun `reports a failed load`() = runTest {
        apis.error = IOException("down")
        assertTrue(queries.findRestaurants() is Result.Error)
    }
}
