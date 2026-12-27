package com.example.feature.auth.usecase

import com.example.auth.biometric.BiometricCredentialStore
import com.example.auth.model.AuthError
import com.example.auth.model.AuthField
import com.example.auth.session.AccountSecurity
import com.example.domain.ErrorExcept
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.AuthValidation
import com.example.shared.lib.FlowUseCase
import com.example.shared.lib.getOrThrow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

data class ChangePasswordInput(val currentPassword: String, val newPassword: String)

/**
 * The password was changed. [reEnrollBiometric]: fingerprint sign-in was set up, and its saved password (the old one)
 * was deleted; ask for the fingerprint now to save the new one, so this device keeps fingerprint sign-in.
 */
data class PasswordChanged(val reEnrollBiometric: Boolean)

/**
 * Changes the account's password. The new one follows the registration rule; the server checks the current one and
 * signs every other device out.
 */
class ChangePasswordUseCase @Inject constructor(
    private val account: AccountSecurity,
    private val biometrics: BiometricCredentialStore,
) : FlowUseCase<ChangePasswordInput, PasswordChanged, PasswordChanged>() {

    override suspend fun flowWork(input: ChangePasswordInput): Flow<PasswordChanged> = flow {
        if (input.currentPassword.isEmpty()) throw ErrorExcept(AuthError.WrongPassword)
        if (!AuthValidation.isValidPassword(input.newPassword)) {
            throw ErrorExcept(AuthError.Validation(AuthField.PASSWORD))
        }
        val wasEnrolled = biometrics.enrolledEmail.first() != null && biometrics.isDeviceCapable()
        account.changePassword(input.currentPassword, input.newPassword).getOrThrow()
        emit(PasswordChanged(reEnrollBiometric = wasEnrolled))
    }

    override suspend fun onSucceedDataHandling(intermediate: PasswordChanged) =
        UseCaseOutputWithStatus.Success(intermediate)
}
