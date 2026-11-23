package com.example.feature.video.assistant

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.feature.video.api.VideoAssistantContract
import com.example.feature.video.api.VideoRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoRequestTest {
    @Test
    fun `requests round-trip through commands`() {
        listOf(
            VideoRequest.OpenFeed(),
            VideoRequest.OpenFeed(autoplay = true),
            VideoRequest.OpenFeed(autoplay = false),
            VideoRequest.SetAutoplay(enabled = true),
            VideoRequest.SetAutoplay(enabled = false),
        ).forEach { request ->
            val command = request.toCommand()
            assertEquals(AppDestination.VIDEO, command.destination)
            assertEquals(request, VideoRequest.from(command))
        }
    }

    @Test
    fun `opening without a choice sends no autoplay value`() {
        assertEquals(emptyMap<String, String>(), VideoRequest.OpenFeed().args)
        assertEquals(mapOf(VideoAssistantContract.PARAM_AUTOPLAY to "off"), VideoRequest.OpenFeed(false).args)
    }

    @Test
    fun `rejects unknown values and functions`() {
        assertNull(VideoRequest.from(AssistantCommand(VideoAssistantContract.SET_AUTOPLAY, AppDestination.VIDEO)))
        assertNull(VideoRequest.from(AssistantCommand(VideoAssistantContract.OPEN_FEED, AppDestination.VIDEO, mapOf("autoplay" to "maybe"))))
        assertNull(VideoRequest.from(AssistantCommand("open_business", AppDestination.BUSINESS)))
    }
}
