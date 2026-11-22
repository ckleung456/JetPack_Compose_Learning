package com.example.feature.doordash.api

import com.example.domain.Error
import com.example.domain.Result

/** A nearby DoorDash restaurant as other modules see it. */
data class RestaurantSummary(
    val id: Long,
    val name: String,
    val description: String?,
    val status: String?,
    val deliveryFee: String?,
    val isLiked: Boolean,
)

/** Read-only access to nearby restaurants for other modules; works without the DoorDash screen. */
interface RestaurantQueries {
    /** Restaurants whose name contains [query] (case-insensitive; blank matches all), by name, with their like status. */
    suspend fun findRestaurants(query: String = ""): Result<List<RestaurantSummary>, Error>
}
