package com.example.feature.chat.usecase

import app.cash.turbine.test
import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.TEST_NOW
import com.example.feature.chat.model.domain.ChatRoomUi
import com.example.feature.chat.model.domain.formatTime
import com.example.feature.chat.room
import com.example.feature.chat.testClock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ObserveRoomsUseCaseTest {

    private val repository = FakeChatRepository()
    private val useCase = ObserveRoomsUseCase(repository, testClock)

    @Test
    fun `maps rooms to list rows with their preview, time and unread count`() = runTest {
        repository.rooms.value = listOf(room("hiking", unread = 2, preview = "Saturday?", activityAt = TEST_NOW - 60_000))

        useCase(Unit).test {
            assertEquals(Progress<Any>(), awaitItem())
            assertEquals(
                Success(listOf(ChatRoomUi("hiking", "Hiking", "Saturday?", formatTime(TEST_NOW - 60_000, TEST_NOW), 2))),
                awaitItem(),
            )
        }
    }

    @Test
    fun `marks rooms with a join or leave on its way, and clears it once done`() = runTest {
        repository.rooms.value = listOf(room("hiking"), room("books"))

        useCase(Unit).test {
            skipItems(2) // progress, first list
            repository.updatingRooms.value = setOf("hiking")
            assertEquals(listOf(true, false), (awaitItem() as Success).result.map { it.isUpdating })
            repository.updatingRooms.value = emptySet()
            assertEquals(listOf(false, false), (awaitItem() as Success).result.map { it.isUpdating })
        }
    }

    @Test
    fun `emits again when a room changes, keeping the repository's order`() = runTest {
        repository.rooms.value = listOf(room("hiking"))

        useCase(Unit).test {
            skipItems(2) // progress, first list
            repository.rooms.value = listOf(room("books", unread = 1), room("hiking"))

            val rows = (awaitItem() as Success).result
            assertEquals(listOf("books", "hiking"), rows.map { it.roomId })
            assertEquals(1, rows.first().unreadCount)
        }
    }
}
