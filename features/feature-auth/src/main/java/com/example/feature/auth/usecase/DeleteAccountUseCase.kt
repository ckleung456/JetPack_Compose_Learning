package com.example.feature.auth.usecase

import com.example.auth.model.AuthError
import com.example.auth.session.AccountSecurity
import com.example.domain.ErrorExcept
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.shared.lib.FlowUseCase
import com.example.shared.lib.getOrThrow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * Deletes the account, after the server checks [input] (its password). Every device is signed out, and the app goes
 * back to sign in. Messages already sent stay in their rooms, shown with "Deleted user".
 */
class DeleteAccountUseCase @Inject constructor(
    private val account: AccountSecurity,
) : FlowUseCase<String, Unit, Unit>() {

    override suspend fun flowWork(input: String): Flow<Unit> = flow {
        if (input.isEmpty()) throw ErrorExcept(AuthError.WrongPassword)
        emit(account.deleteAccount(input).getOrThrow())
    }

    override suspend fun onSucceedDataHandling(intermediate: Unit) =
        UseCaseOutputWithStatus.Success(intermediate)
}
