package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.domain.Result
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.RoomSummary
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class CreateRoomUseCaseTest {

    private val repository = FakeChatRepository()
    private val useCase = CreateRoomUseCase(repository)

    @Test
    fun `emits the created room once`() = runTest {
        assertEquals(
            listOf(Progress(), Success(RoomSummary("hiking club", "Hiking Club"))),
            useCase("  Hiking   Club ").toList(),
        )
    }

    @Test
    fun `a used name fails with NameTaken carrying the existing room`() = runTest {
        val existing = RoomSummary("hiking club", "Hiking Club")
        repository.createResult = { Result.Error(ChatError.NameTaken(existing)) }

        val failed = useCase("hiking club").toList().last() as Failed

        assertEquals(ChatError.NameTaken(existing), failed.error)
    }

    @Test
    fun `passes on other errors unchanged`() = runTest {
        repository.createResult = { Result.Error(ChatError.NotConnected) }

        assertEquals(ChatError.NotConnected, (useCase("x").toList().last() as Failed).error)
    }
}
