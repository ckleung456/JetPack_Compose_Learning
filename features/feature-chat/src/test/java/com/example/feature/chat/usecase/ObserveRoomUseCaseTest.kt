package com.example.feature.chat.usecase

import app.cash.turbine.test
import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.room
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ObserveRoomUseCaseTest {

    private val repository = FakeChatRepository()
    private val useCase = ObserveRoomUseCase(repository)

    @Test
    fun `emits the room's name`() = runTest {
        repository.rooms.value = listOf(room("hiking"))

        useCase("hiking").test {
            assertEquals(Progress<Any>(), awaitItem())
            assertEquals(Success("Hiking"), awaitItem())
        }
    }

    @Test
    fun `fails with RoomNotFound for a room that isn't on this device`() = runTest {
        useCase("gone").test {
            skipItems(1)
            assertEquals(ChatError.RoomNotFound, (awaitItem() as Failed).error)
            awaitComplete()
        }
    }

    @Test
    fun `fails with RoomNotFound once the room is deleted`() = runTest {
        repository.rooms.value = listOf(room("hiking"))

        useCase("hiking").test {
            skipItems(2)
            repository.deleteRoom("hiking")

            assertEquals(ChatError.RoomNotFound, (awaitItem() as Failed).error)
            awaitComplete()
        }
    }
}
