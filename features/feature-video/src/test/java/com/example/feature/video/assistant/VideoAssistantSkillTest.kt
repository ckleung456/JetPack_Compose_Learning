package com.example.feature.video.assistant

import com.example.domain.assistant.AppDestination
import com.example.feature.video.api.VideoAssistantContract
import com.example.feature.video.api.VideoAutoplayChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoAssistantSkillTest {
    private val skill = VideoAssistantSkill()

    @Test
    fun `choice values are the contract's values`() {
        assertEquals(VideoAutoplayChoice.entries.map { it.argValue }.toSet(), VideoAssistantSkill.autoplayChoice.options.keys)
    }

    @Test
    fun `opening keeps autoplay optional with no default, setting requires it`() {
        val open = skill.functions.single { it.id == VideoAssistantContract.OPEN_FEED }.param(VideoAssistantContract.PARAM_AUTOPLAY)!!
        assertEquals(false, open.required)
        assertNull(open.defaultValue)
        val set = skill.functions.single { it.id == VideoAssistantContract.SET_AUTOPLAY }.param(VideoAssistantContract.PARAM_AUTOPLAY)!!
        assertEquals(true, set.required)
        skill.functions.forEach { assertEquals(AppDestination.VIDEO, it.destination) }
    }
}
