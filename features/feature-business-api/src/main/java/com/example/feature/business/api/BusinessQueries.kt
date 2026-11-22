package com.example.feature.business.api

import com.example.domain.Error
import com.example.domain.Result

/** A nearby business as other modules see it: display-ready values, independent of the Business screen's UI models. */
data class BusinessSummary(
    val id: String,
    val name: String,
    val category: BusinessCategoryChoice,
    val ratingText: String,
    val reviewCount: Int,
    val priceText: String?,
    val distanceText: String?,
    val address: String,
    val isLiked: Boolean,
)

/** Businesses near [searchAddress], the address the Business screen currently searches. */
data class BusinessSearchResult(
    val searchAddress: String,
    val businesses: List<BusinessSummary>,
)

/**
 * Read-only access to Business data for other modules. It does not need the Business screen to be open: it reuses
 * what the screen last loaded for the current address, or loads it.
 */
interface BusinessQueries {
    /**
     * Businesses whose name contains [query] (case-insensitive; blank matches all) in [category], sorted by name.
     * Fails only if nothing could be loaded.
     */
    suspend fun findBusinesses(
        query: String = "",
        category: BusinessCategoryChoice = BusinessCategoryChoice.ALL,
    ): Result<BusinessSearchResult, Error>
}
