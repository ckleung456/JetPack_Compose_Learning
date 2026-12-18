package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.chat.FakeChatNotifier
import com.example.feature.chat.FakeChatRepository
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkRoomReadUseCaseTest {

    private val repository = FakeChatRepository()
    private val notifier = FakeChatNotifier()
    private val useCase = MarkRoomReadUseCase(repository, notifier)

    @Test
    fun `marks the room read and clears its notification`() = runTest {
        assertEquals(listOf(Progress(), Success(Unit)), useCase("hiking").toList())
        assertEquals(listOf("hiking"), repository.markedRead)
        assertEquals(listOf("hiking"), notifier.cancelled)
    }
}
