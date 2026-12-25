package com.example.feature.chat.usecase

import com.example.auth.model.AuthError
import com.example.domain.Result
import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.chat.ProfileGraph
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.module.local.ChatProfileRepository
import com.example.auth.model.SessionState
import com.example.auth.mode.AppMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SetDisplayNameUseCaseTest {

    private val graph = ProfileGraph()
    private val account = graph.account
    private val useCase = graph.setDisplayName()

    private fun accountName() = (account.state.value as SessionState.SignedIn).user.displayName

    @Test
    fun `saves the trimmed name on the account and emits it`() = runTest {
        assertEquals(listOf(Progress(), Success("Sam Lee")), useCase("  Sam   Lee ").toList())
        assertEquals("Sam Lee", accountName())
    }

    @Test
    fun `rejects blank and too long names without calling the server`() = runTest {
        account.renameResult = Result.Error(AuthError.Network) // would show up if the server were called
        listOf("", "   ", "x".repeat(ChatProfileRepository.MAX_NAME_LENGTH + 1)).forEach { name ->
            assertEquals(ChatError.InvalidDisplayName, (useCase(name).toList().last() as Failed).error)
        }
        assertEquals("Sam", accountName())
    }

    @Test
    fun `accepts a name of the maximum length`() = runTest {
        val name = "x".repeat(ChatProfileRepository.MAX_NAME_LENGTH)
        assertEquals(Success(name), useCase(name).toList().last())
    }

    @Test
    fun `passes on a server failure`() = runTest {
        account.renameResult = Result.Error(AuthError.Network)
        assertEquals(AuthError.Network, (useCase("Robin").toList().last() as Failed).error)
    }

    @Test
    fun `without the server it saves the local name and never calls the account`() = runTest {
        val local = ProfileGraph(mode = AppMode.LOCAL)
        local.account.renameResult = Result.Error(AuthError.Network) // would show up if the account were called

        assertEquals(Success("Robin"), local.setDisplayName()(" Robin ").toList().last())
        assertEquals("Robin", local.local.profile.first().displayName)
        assertEquals("Sam", (local.account.state.value as SessionState.SignedIn).user.displayName)
    }
}
