package com.example.feature.chat.usecase

import com.example.domain.Result
import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.chat.FakeChatNotifier
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.RoomPending
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.room
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryRoomUseCaseTest {

    private val repository = FakeChatRepository()
    private val notifier = FakeChatNotifier()
    private val useCase = RetryRoomUseCase(repository, notifier)

    @Test
    fun `retries a pending join and reports it joined`() = runTest {
        repository.rooms.value = listOf(room("hiking", pending = RoomPending.JOIN))

        assertEquals(listOf(Progress(), Success(RoomPending.JOIN)), useCase("hiking").toList())
        assertEquals(listOf(RoomSummary("hiking", "Hiking")), repository.joined)
        assertNull(repository.rooms.value.single().pending)
    }

    @Test
    fun `retries a pending leave, removing the room and its notification`() = runTest {
        repository.rooms.value = listOf(room("hiking", pending = RoomPending.LEAVE))

        assertEquals(listOf(Progress(), Success(RoomPending.LEAVE)), useCase("hiking").toList())
        assertTrue(repository.rooms.value.isEmpty())
        assertEquals(listOf("hiking"), notifier.cancelled)
    }

    @Test
    fun `a retry that fails again reports why and keeps the room pending`() = runTest {
        repository.rooms.value = listOf(room("hiking", pending = RoomPending.JOIN))
        repository.joinResult = Result.Error(ChatError.NotConnected)

        assertEquals(ChatError.NotConnected, (useCase("hiking").toList().last() as Failed).error)
        assertEquals(RoomPending.JOIN, repository.rooms.value.single().pending)
    }

    @Test
    fun `does nothing for a room with nothing pending, and fails for a room that is gone`() = runTest {
        repository.rooms.value = listOf(room("hiking"))

        assertEquals(listOf(Progress(), Success(null)), useCase("hiking").toList())
        assertTrue(repository.joined.isEmpty() && repository.deleted.isEmpty())
        assertEquals(ChatError.RoomNotFound, (useCase("books").toList().last() as Failed).error)
    }
}
