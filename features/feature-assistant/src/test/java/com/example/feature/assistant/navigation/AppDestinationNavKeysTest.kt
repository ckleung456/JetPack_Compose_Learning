package com.example.feature.assistant.navigation

import com.example.domain.assistant.AppDestination
import com.example.feature.assistant.domain.GlobalAssistantSkill
import com.example.feature.business.api.BusinessRoute
import com.example.feature.country.api.CountryRoute
import com.example.feature.doordash.api.DoordashRoute
import com.example.feature.video.api.VideoRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppDestinationNavKeysTest {
    @Test
    fun `every destination maps to its tab and back`() {
        assertEquals(CountryRoute.Countries, AppDestination.COUNTRIES.toNavKey())
        assertEquals(DoordashRoute.Restaurants, AppDestination.DOORDASH.toNavKey())
        assertEquals(BusinessRoute.Businesses, AppDestination.BUSINESS.toNavKey())
        assertEquals(VideoRoute.Feed, AppDestination.VIDEO.toNavKey())
        AppDestination.entries.forEach { assertEquals(it, it.toNavKey().toAppDestination()) }
        assertNull(BusinessRoute.BusinessDetail("id").toAppDestination())
    }

    @Test
    fun `every open-feature value names a destination`() {
        assertEquals(GlobalAssistantSkill.destinationChoice.options.keys, GlobalAssistantSkill.destinations.keys)
        assertEquals(AppDestination.entries.toSet(), GlobalAssistantSkill.destinations.values.toSet())
    }
}
