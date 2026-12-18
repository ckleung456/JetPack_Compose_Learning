package com.example.feature.chat.usecase

import app.cash.turbine.test
import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.room
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ObserveTotalUnreadUseCaseTest {

    private val repository = FakeChatRepository()
    private val useCase = ObserveTotalUnreadUseCase(repository)

    @Test
    fun `counts unread messages across rooms and follows changes`() = runTest {
        repository.rooms.value = listOf(room("hiking", unread = 2), room("books", unread = 3))

        useCase(Unit).test {
            assertEquals(Progress<Any>(), awaitItem())
            assertEquals(Success(5), awaitItem())

            repository.rooms.value = listOf(room("hiking"), room("books"))
            assertEquals(Success(0), awaitItem())
        }
    }
}
