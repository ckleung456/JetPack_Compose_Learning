package com.example.feature.country.api

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CountryRequestTest {
    @Test
    fun `every request survives a round trip through a command`() {
        listOf(CountryRequest.Search("ca"), CountryRequest.ClearSearch, CountryRequest.Open("Japan")).forEach { request ->
            val command = request.toCommand()
            assertEquals(AppDestination.COUNTRIES, command.destination)
            assertEquals(request, CountryRequest.from(command))
        }
    }

    @Test
    fun `incomplete or foreign commands are rejected`() {
        assertNull(CountryRequest.from(AssistantCommand(CountryAssistantContract.OPEN, AppDestination.COUNTRIES)))
        assertNull(CountryRequest.from(AssistantCommand("open_business", AppDestination.BUSINESS, mapOf("name" to "x"))))
    }
}
