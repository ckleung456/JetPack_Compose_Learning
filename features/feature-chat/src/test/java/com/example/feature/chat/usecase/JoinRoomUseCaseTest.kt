package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.model.domain.RoomSummary
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class JoinRoomUseCaseTest {

    private val repository = FakeChatRepository()
    private val useCase = JoinRoomUseCase(repository)

    @Test
    fun `joins the room and emits its id to open it`() = runTest {
        val room = RoomSummary("book club", "Book Club")

        assertEquals(listOf(Progress(), Success("book club")), useCase(room).toList())
        assertEquals(listOf(room), repository.joined)
    }
}
