package com.example.feature.doordash.api

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DoordashRequestTest {
    @Test
    fun `every request survives a round trip through a command`() {
        listOf(DoordashRequest.Refresh, DoordashRequest.Open("Chipotle"), DoordashRequest.SetLiked("Chipotle", false)).forEach { request ->
            val command = request.toCommand()
            assertEquals(AppDestination.DOORDASH, command.destination)
            assertEquals(request, DoordashRequest.from(command))
        }
    }

    @Test
    fun `incomplete or foreign commands are rejected`() {
        assertNull(DoordashRequest.from(AssistantCommand(DoordashAssistantContract.OPEN, AppDestination.DOORDASH)))
        assertNull(DoordashRequest.from(AssistantCommand("refresh_businesses", AppDestination.BUSINESS)))
    }
}
