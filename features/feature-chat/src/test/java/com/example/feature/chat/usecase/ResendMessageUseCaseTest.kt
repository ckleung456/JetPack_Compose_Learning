package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.domain.Result
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.model.domain.ChatError
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ResendMessageUseCaseTest {

    private val repository = FakeChatRepository()
    private val useCase = ResendMessageUseCase(repository)

    @Test
    fun `resends the message`() = runTest {
        assertEquals(listOf(Progress(), Success(Unit)), useCase("m1").toList())
        assertEquals(listOf("m1"), repository.resent)
    }

    @Test
    fun `fails when it still can't be sent`() = runTest {
        repository.resendResult = Result.Error(ChatError.NotConnected)

        assertEquals(ChatError.NotConnected, (useCase("m1").toList().last() as Failed).error)
    }
}
