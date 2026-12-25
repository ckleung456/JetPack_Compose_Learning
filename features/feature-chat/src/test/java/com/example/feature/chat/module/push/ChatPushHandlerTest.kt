package com.example.feature.chat.module.push

import com.example.feature.chat.FakeChatNotifier
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.message
import com.example.push.PushMessageHandler
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatPushHandlerTest {

    private val repository = FakeChatRepository()
    private val notifier = FakeChatNotifier()
    private val handler = ChatPushHandler(repository, notifier)

    private val payload = mapOf(
        "type" to "chat_msg",
        "id" to "m1",
        "roomId" to "hiking club",
        "roomName" to "Hiking Club",
        "senderId" to "alex",
        "senderName" to "Alex",
        "text" to "Saturday?",
        "sentAt" to "1000",
    )

    @Test
    fun `accepts only chat pushes`() {
        assertTrue(handler.canHandle(payload))
        assertFalse(handler.canHandle(mapOf("type" to "something_else")))
    }

    @Test
    fun `stores a new message from someone else and shows a notification`() = runTest {
        repository.pushResult = { message("m1", "hiking club") }

        handler.handle(payload)

        assertEquals(listOf("m1"), repository.pushed.map { it.id })
        assertEquals(listOf("m1"), notifier.shown.map { it.id })
    }

    @Test
    fun `stores but does not notify again when the push channel already showed it`() = runTest {
        repository.pushResult = { message("m1", "hiking club") }

        handler.handle(payload + (PushMessageHandler.KEY_NOTIFICATION_SHOWN to "true"))

        assertEquals(listOf("m1"), repository.pushed.map { it.id })
        assertTrue(notifier.shown.isEmpty())
    }

    @Test
    fun `stores a silent push without notifying`() = runTest {
        repository.pushResult = { message("m1", "hiking club") }

        handler.handle(payload + ("silent" to "1"))

        assertEquals(listOf(true), repository.pushed.map { it.silent })
        assertTrue(notifier.shown.isEmpty())
    }

    @Test
    fun `does not notify for duplicates or own messages`() = runTest {
        repository.pushResult = { null }
        handler.handle(payload)
        repository.pushResult = { message("m2", "hiking club", mine = true) }
        handler.handle(payload + ("id" to "m2"))

        assertTrue(notifier.shown.isEmpty())
    }

    @Test
    fun `ignores a malformed payload`() = runTest {
        handler.handle(payload - "roomId")

        assertTrue(repository.pushed.isEmpty())
    }
}
