package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.chat.FakePreferencesDataStore
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.module.local.ChatProfileRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetDisplayNameUseCaseTest {

    private val profiles = ChatProfileRepository(FakePreferencesDataStore())
    private val useCase = SetDisplayNameUseCase(profiles)

    @Test
    fun `saves the trimmed name and emits it`() = runTest {
        assertEquals(listOf(Progress(), Success("Sam")), useCase("  Sam ").toList())
        assertEquals("Sam", profiles.profile.first().displayName)
    }

    @Test
    fun `rejects blank and too long names without saving`() = runTest {
        listOf("", "   ", "x".repeat(ChatProfileRepository.MAX_NAME_LENGTH + 1)).forEach { name ->
            assertEquals(ChatError.InvalidDisplayName, (useCase(name).toList().last() as Failed).error)
        }
        assertNull(profiles.profile.first().displayName)
    }

    @Test
    fun `accepts a name of the maximum length`() = runTest {
        val name = "x".repeat(ChatProfileRepository.MAX_NAME_LENGTH)
        assertEquals(Success(name), useCase(name).toList().last())
    }
}
