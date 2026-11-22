package com.example.feature.country.api

import com.example.domain.Error
import com.example.domain.Result

/** A country as other modules see it. */
data class CountrySummary(
    val name: String,
    val code: String?,
    val capital: String?,
    val region: String?,
    val language: String?,
    val currency: String?,
)

/** Read-only access to the country list for other modules; works without the Countries screen. */
interface CountryQueries {
    /** Countries whose name, code or capital contains [query] (case-insensitive; blank matches all), by name. */
    suspend fun findCountries(query: String = ""): Result<List<CountrySummary>, Error>
}
