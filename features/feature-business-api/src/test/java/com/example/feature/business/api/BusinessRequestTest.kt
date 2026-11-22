package com.example.feature.business.api

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BusinessRequestTest {
    private val all = listOf(
        BusinessRequest.Search("ab"),
        BusinessRequest.Find("1 Market St"),
        BusinessRequest.Find("1 Market St", query = "ab", category = BusinessCategoryChoice.PIZZA),
        BusinessRequest.Filter(BusinessCategoryChoice.BEER),
        BusinessRequest.SetAddress("1 Market St"),
        BusinessRequest.UseCurrentLocation,
        BusinessRequest.Refresh,
        BusinessRequest.Open("Tony's"),
        BusinessRequest.SetLiked("Tony's", liked = true),
        BusinessRequest.SetLiked("Tony's", liked = false),
    )

    @Test
    fun `every request survives a round trip through a command`() {
        all.forEach { request ->
            val command = request.toCommand()
            assertEquals(AppDestination.BUSINESS, command.destination)
            assertEquals(request, BusinessRequest.from(command))
        }
    }

    @Test
    fun `commands are written with the contract's names`() {
        assertEquals(
            AssistantCommand(BusinessAssistantContract.FILTER, AppDestination.BUSINESS, mapOf("category" to "beer")).args,
            BusinessRequest.Filter(BusinessCategoryChoice.BEER).toCommand().args
        )
        assertEquals(mapOf("name" to "x", "liked" to "false"), BusinessRequest.SetLiked("x", false).args)
    }

    @Test
    fun `incomplete or foreign commands are rejected, a missing liked means like`() {
        assertNull(BusinessRequest.from(AssistantCommand(BusinessAssistantContract.SEARCH, AppDestination.BUSINESS)))
        assertNull(BusinessRequest.from(AssistantCommand(BusinessAssistantContract.FILTER, AppDestination.BUSINESS, mapOf("category" to "wine"))))
        assertNull(BusinessRequest.from(AssistantCommand("open_country", AppDestination.COUNTRIES, mapOf("name" to "x"))))
        assertEquals(
            BusinessRequest.SetLiked("x", liked = true),
            BusinessRequest.from(AssistantCommand(BusinessAssistantContract.SET_LIKED, AppDestination.BUSINESS, mapOf("name" to "x")))
        )
        assertEquals(BusinessCategoryChoice.PIZZA, BusinessCategoryChoice.fromArg("pizza"))
        assertNull(BusinessCategoryChoice.fromArg(null))
    }

    @Test
    fun `find writes the address and category, the query only when given, and defaults to all`() {
        assertEquals(
            mapOf("address" to "1 Market St", "query" to "ab", "category" to "pizza"),
            BusinessRequest.Find("1 Market St", "ab", BusinessCategoryChoice.PIZZA).args
        )
        assertEquals(mapOf("address" to "1 Market St", "category" to "all"), BusinessRequest.Find("1 Market St", " ").args)
        assertEquals(
            BusinessRequest.Find("1 Market St"),
            BusinessRequest.from(AssistantCommand(BusinessAssistantContract.FIND, AppDestination.BUSINESS, mapOf("address" to "1 Market St")))
        )
        assertNull(BusinessRequest.from(AssistantCommand(BusinessAssistantContract.FIND, AppDestination.BUSINESS, mapOf("query" to "ab"))))
    }
}
