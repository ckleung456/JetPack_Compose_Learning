package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.domain.Result
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.RoomPending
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

    @Test
    fun `fails with the reason when the server doesn't confirm, and the room stays pending`() = runTest {
        repository.joinResult = Result.Error(ChatError.NotConnected)

        val outputs = useCase(RoomSummary("book club", "Book Club")).toList()

        assertEquals(Progress<String>(), outputs.first())
        assertEquals(ChatError.NotConnected, (outputs.last() as Failed).error)
        assertEquals(RoomPending.JOIN, repository.rooms.value.single().pending)
    }
}
