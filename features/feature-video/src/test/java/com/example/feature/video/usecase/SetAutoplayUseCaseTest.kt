package com.example.feature.video.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.video.FakeVideoSettingsRepository
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetAutoplayUseCaseTest {

    private val repository = FakeVideoSettingsRepository()
    private val useCase = SetAutoplayUseCase(repository)

    @Test
    fun `saves the value, emits it once and completes`() = runTest {
        assertEquals(
            listOf(UseCaseOutputWithStatus.Progress(), UseCaseOutputWithStatus.Success(false)),
            useCase(false).toList(),
        )
        assertFalse(repository.state.value.autoplay)

        useCase(true).toList()
        assertTrue(repository.state.value.autoplay)
    }

    @Test
    fun `a failed write is reported, not thrown, and nothing changes`() = runTest {
        repository.failWrites = true

        val outputs = useCase(false).toList()

        assertTrue("$outputs", outputs.last() is UseCaseOutputWithStatus.Failed)
        assertTrue(repository.state.value.autoplay)
    }
}
