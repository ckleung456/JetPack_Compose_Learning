package com.example.feature.chat.usecase

import app.cash.turbine.test
import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.model.domain.ConnectionState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ObserveConnectionUseCaseTest {

    private val repository = FakeChatRepository()
    private val useCase = ObserveConnectionUseCase(repository)

    @Test
    fun `online only while connected, and only changes are emitted`() = runTest {
        repository.connectionState.value = ConnectionState.DISCONNECTED

        useCase(Unit).test {
            assertEquals(Progress<Any>(), awaitItem())
            assertEquals(Success(false), awaitItem())

            repository.connectionState.value = ConnectionState.CONNECTING // still offline: nothing new
            repository.connectionState.value = ConnectionState.CONNECTED
            assertEquals(Success(true), awaitItem())

            repository.connectionState.value = ConnectionState.DISCONNECTED
            assertEquals(Success(false), awaitItem())
        }
    }
}
