package com.example.feature.chat.usecase

import app.cash.turbine.test
import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.chat.FakePreferencesDataStore
import com.example.feature.chat.module.local.ChatProfileRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObserveProfileUseCaseTest {

    private val profiles = ChatProfileRepository(FakePreferencesDataStore())
    private val useCase = ObserveProfileUseCase(profiles)

    @Test
    fun `has a user id and no name at first, then the saved name`() = runTest {
        useCase(Unit).test {
            skipItems(1)
            val first = (awaitItem() as Success).result
            assertTrue(first.userId.isNotBlank())
            assertNull(first.displayName)

            profiles.setDisplayName("Sam")

            val named = (expectMostRecentItem() as Success).result
            assertEquals("Sam", named.displayName)
            assertEquals(first.userId, named.userId)
        }
    }
}
