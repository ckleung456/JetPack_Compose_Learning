package com.example.feature.chat.usecase

import com.example.auth.session.AccountActions
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.shared.lib.FlowUseCase
import com.example.shared.lib.getOrThrow
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

@ViewModelScoped
class SignOutUseCase @Inject constructor(
    private val account: AccountActions,
) : FlowUseCase<Boolean, Unit, Unit>() {

    override suspend fun flowWork(input: Boolean): Flow<Unit> = flow {
        emit(account.signOut(everywhere = input).getOrThrow())
    }

    override suspend fun onSucceedDataHandling(intermediate: Unit) =
        UseCaseOutputWithStatus.Success(Unit)
}
