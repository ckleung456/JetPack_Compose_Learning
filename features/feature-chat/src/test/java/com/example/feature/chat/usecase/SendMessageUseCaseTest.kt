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
import org.junit.Assert.assertTrue
import org.junit.Test

class SendMessageUseCaseTest {

    private val repository = FakeChatRepository()
    private val useCase = SendMessageUseCase(repository)

    @Test
    fun `sends the text to the room`() = runTest {
        assertEquals(listOf(Progress(), Success(Unit)), useCase(SendMessageUseCase.Input("hiking", "Hi")).toList())
        assertEquals(listOf("hiking" to "Hi"), repository.sentTexts)
    }

    @Test
    fun `fails with the repository's error when it can't be sent`() = runTest {
        repository.sendResult = Result.Error(ChatError.Timeout)

        val failed = useCase(SendMessageUseCase.Input("hiking", "Hi")).toList().last() as Failed

        assertEquals(ChatError.Timeout, failed.error)
    }

    @Test
    fun `does not send blank text`() = runTest {
        assertTrue(useCase(SendMessageUseCase.Input("hiking", "  ")).toList().single() is Failed)
        assertTrue(repository.sentTexts.isEmpty())
    }
}
