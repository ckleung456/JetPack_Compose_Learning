package com.example.feature.chat.usecase

import com.example.auth.model.AuthError
import com.example.auth.model.SessionState
import com.example.domain.Result
import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.chat.FakeAccount
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SignOutUseCaseTest {

    private val account = FakeAccount()
    private val useCase = SignOutUseCase(account)

    @Test
    fun `signs out of this device`() = runTest {
        assertEquals(Success(Unit), useCase(false).toList().last())
        assertEquals(listOf(false), account.signOuts)
        assertEquals(SessionState.SignedOut, account.state.value)
    }

    @Test
    fun `reports a failed sign out of all devices`() = runTest {
        account.signOutResult = Result.Error(AuthError.Network)
        assertEquals(AuthError.Network, (useCase(true).toList().last() as Failed).error)
        assertEquals(listOf(true), account.signOuts)
    }
}
