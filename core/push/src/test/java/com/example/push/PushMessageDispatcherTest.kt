package com.example.push

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PushMessageDispatcherTest {

    private class RecordingHandler(private val type: String, private val fail: Boolean = false) : PushMessageHandler {
        val received = mutableListOf<Map<String, String>>()
        override fun canHandle(data: Map<String, String>) = data["type"] == type
        override suspend fun handle(data: Map<String, String>) {
            received += data
            if (fail) error("boom")
        }
    }

    @Test
    fun `routes payloads only to handlers that accept them`() = runTest {
        val chat = RecordingHandler("chat")
        val other = RecordingHandler("other")
        PushMessageDispatcher(setOf(chat, other)).dispatch(mapOf("type" to "chat"))

        assertEquals(1, chat.received.size)
        assertTrue(other.received.isEmpty())
    }

    @Test
    fun `a failing handler does not stop the others`() = runTest {
        val failing = RecordingHandler("chat", fail = true)
        val ok = RecordingHandler("chat")
        PushMessageDispatcher(linkedSetOf(failing, ok)).dispatch(mapOf("type" to "chat"))

        assertEquals(1, ok.received.size)
    }
}
