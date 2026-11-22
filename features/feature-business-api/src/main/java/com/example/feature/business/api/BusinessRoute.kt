package com.example.feature.business.api

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable
sealed interface BusinessRoute : NavKey {

    @Serializable
    data object Businesses: BusinessRoute

    @Serializable
    data class BusinessDetail(
        val detailId: String
    ) : BusinessRoute
}