package com.example.feature.assistant.appfunctions

import androidx.appfunctions.AppFunctionSerializable
import com.example.feature.business.api.BusinessSearchResult
import com.example.feature.business.api.BusinessSummary
import com.example.feature.country.api.CountrySummary
import com.example.feature.doordash.api.RestaurantSummary

// AppFunction result types. They mirror the feature API models but live here, so the API modules don't depend on
// the AppFunctions library and the schema shown to agents can change without touching the feature contracts.

/**
 * A nearby business.
 *
 * @property id The business's id.
 * @property name The business's name.
 * @property category "pizza" or "beer".
 * @property rating The star rating, e.g. "4.5".
 * @property reviewCount How many reviews it has.
 * @property price The price level, e.g. "$$", if known.
 * @property distance How far it is, e.g. "0.4 mi", if known.
 * @property address The business's address.
 * @property isLiked Whether the user liked it in the app.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class BusinessInfo(
    val id: String,
    val name: String,
    val category: String,
    val rating: String,
    val reviewCount: Int,
    val price: String?,
    val distance: String?,
    val address: String,
    val isLiked: Boolean,
)

/**
 * Businesses found near the app's current search address.
 *
 * @property searchAddress The address the app searches near.
 * @property businesses The matching businesses, sorted by name.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class BusinessSearchInfo(val searchAddress: String, val businesses: List<BusinessInfo>)

/**
 * A country.
 *
 * @property name The country's name.
 * @property code The ISO country code, e.g. "CA".
 * @property capital The capital city.
 * @property region The world region.
 * @property language The main language.
 * @property currency The currency code, e.g. "CAD".
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class CountryInfo(
    val name: String,
    val code: String?,
    val capital: String?,
    val region: String?,
    val language: String?,
    val currency: String?,
)

/**
 * Countries found.
 *
 * @property countries The matching countries, sorted by name.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class CountrySearchInfo(val countries: List<CountryInfo>)

/**
 * A nearby DoorDash restaurant.
 *
 * @property id The restaurant's id.
 * @property name The restaurant's name.
 * @property description What it serves.
 * @property status Whether it is open, and delivery time.
 * @property deliveryFee The delivery fee.
 * @property isLiked Whether the user liked it in the app.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class RestaurantInfo(
    val id: Long,
    val name: String,
    val description: String?,
    val status: String?,
    val deliveryFee: String?,
    val isLiked: Boolean,
)

/**
 * Restaurants found.
 *
 * @property restaurants The matching restaurants, sorted by name.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class RestaurantSearchInfo(val restaurants: List<RestaurantInfo>)

internal fun BusinessSummary.toInfo() = BusinessInfo(
    id = id, name = name, category = category.argValue, rating = ratingText, reviewCount = reviewCount,
    price = priceText, distance = distanceText, address = address, isLiked = isLiked,
)

internal fun BusinessSearchResult.toInfo() = BusinessSearchInfo(searchAddress, businesses.map { it.toInfo() })

internal fun CountrySummary.toInfo() = CountryInfo(name, code, capital, region, language, currency)

internal fun RestaurantSummary.toInfo() = RestaurantInfo(id, name, description, status, deliveryFee, isLiked)
