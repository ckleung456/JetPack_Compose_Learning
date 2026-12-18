package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.chat.FakeChatNotifier
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.room
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteRoomUseCaseTest {

    private val repository = FakeChatRepository().apply { rooms.value = listOf(room("hiking")) }
    private val notifier = FakeChatNotifier()
    private val useCase = DeleteRoomUseCase(repository, notifier)

    @Test
    fun `deletes the room and clears its notification`() = runTest {
        assertEquals(listOf(Progress(), Success(Unit)), useCase("hiking").toList())
        assertEquals(listOf("hiking"), repository.deleted)
        assertTrue(repository.rooms.value.isEmpty())
        assertEquals(listOf("hiking"), notifier.cancelled)
    }
}
