package com.example.feature.chat.usecase

import app.cash.turbine.test
import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.TEST_NOW
import com.example.feature.chat.model.domain.MessageStatus
import com.example.feature.chat.model.domain.formatTime
import com.example.feature.chat.message
import com.example.feature.chat.testClock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ObserveMessagesUseCaseTest {

    private val repository = FakeChatRepository()
    private val useCase = ObserveMessagesUseCase(repository, testClock)

    @Test
    fun `maps messages to bubbles, newest first, with the sender's name only at the start of a run`() = runTest {
        // Stored newest first: Alex, Alex, me.
        repository.messages.value = mapOf(
            "hiking" to listOf(
                message("m3", "hiking", sentAt = TEST_NOW - 1_000),
                message("m2", "hiking", sentAt = TEST_NOW - 2_000),
                message("m1", "hiking", mine = true, status = MessageStatus.FAILED, sentAt = TEST_NOW - 3_000),
            )
        )

        useCase(ObserveMessagesUseCase.Input("hiking", limit = 50)).test {
            skipItems(1)
            val bubbles = (awaitItem() as Success).result

            assertEquals(listOf("m3", "m2", "m1"), bubbles.map { it.id })
            // m2 starts Alex's run (the message before it is mine); m3 continues it.
            assertEquals(listOf(false, true, false), bubbles.map { it.showSender })
            assertEquals(MessageStatus.FAILED, bubbles.last().status)
            assertEquals(formatTime(TEST_NOW - 1_000, TEST_NOW), bubbles.first().timeLabel)
        }
    }

    @Test
    fun `an empty room has no bubbles`() = runTest {
        useCase(ObserveMessagesUseCase.Input("hiking", limit = 50)).test {
            skipItems(1)
            assertEquals(emptyList<Any>(), (awaitItem() as Success).result)
        }
    }
}
