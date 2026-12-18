package com.example.push.jpush

import com.example.push.PushMessageHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JPushPayloadsTest {

    @Test
    fun `turns top-level values into strings, numbers included`() {
        val data = JPushPayloads.toData("""{"type":"chat_msg","id":"m1","sentAt":1700000000000}""", notificationShown = false)

        assertEquals(mapOf("type" to "chat_msg", "id" to "m1", "sentAt" to "1700000000000"), data)
    }

    @Test
    fun `marks payloads whose notification was already shown`() {
        val data = JPushPayloads.toData("""{"type":"chat_msg"}""", notificationShown = true)

        assertEquals("true", data[PushMessageHandler.KEY_NOTIFICATION_SHOWN])
        assertEquals("chat_msg", data["type"])
    }

    @Test
    fun `drops nested objects and arrays`() {
        val data = JPushPayloads.toData("""{"type":"chat_msg","nested":{"a":1},"list":[1,2]}""", notificationShown = false)

        assertEquals(mapOf("type" to "chat_msg"), data)
    }

    @Test
    fun `returns nothing for missing, malformed or non-object extras`() {
        listOf(null, "", "  ", "not json", "[1,2]", "\"text\"", "{}").forEach { extras ->
            assertTrue("extras=$extras", JPushPayloads.toData(extras, notificationShown = true).isEmpty())
        }
    }
}
