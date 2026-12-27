package com.example.feature.auth.usecase

import com.example.auth.biometric.BiometricCredentialStore
import com.example.auth.model.AuthError
import com.example.auth.model.AuthField
import com.example.auth.session.AccountSecurity
import com.example.domain.ErrorExcept
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.AuthValidation
import com.example.feature.auth.model.domain.ChangePassword
import com.example.shared.lib.FlowUseCase
import com.example.shared.lib.getOrThrow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

class ChangePasswordUseCase @Inject constructor(
    private val account: AccountSecurity,
    private val biometrics: BiometricCredentialStore,
) : FlowUseCase<ChangePassword.Input, Boolean, ChangePassword.Output>() {

    override suspend fun flowWork(input: ChangePassword.Input): Flow<Boolean> = flow {
        if (input.currentPassword.isEmpty()) throw ErrorExcept(AuthError.WrongPassword)
        if (!AuthValidation.isValidPassword(input.newPassword)) {
            throw ErrorExcept(AuthError.Validation(AuthField.PASSWORD))
        }
        val wasEnrolled = biometrics.enrolledEmail.first() != null && biometrics.isDeviceCapable()
        account.changePassword(input.currentPassword, input.newPassword).getOrThrow()
        emit(wasEnrolled)
    }

    override suspend fun onSucceedDataHandling(intermediate: Boolean) =
        UseCaseOutputWithStatus.Success(ChangePassword.Output(reEnrollBiometric = intermediate))
}
