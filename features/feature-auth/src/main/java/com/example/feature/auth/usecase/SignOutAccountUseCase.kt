package com.example.feature.auth.usecase

import com.example.auth.session.AccountActions
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.shared.lib.FlowUseCase
import com.example.shared.lib.getOrThrow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/** Signs out of this device, or of every device ([input] = everywhere). The app then shows sign in. */
class SignOutAccountUseCase @Inject constructor(
    private val account: AccountActions,
) : FlowUseCase<Boolean, Unit, Unit>() {

    override suspend fun flowWork(input: Boolean): Flow<Unit> =
        flow { emit(account.signOut(everywhere = input).getOrThrow()) }

    override suspend fun onSucceedDataHandling(intermediate: Unit) =
        UseCaseOutputWithStatus.Success(intermediate)
}
