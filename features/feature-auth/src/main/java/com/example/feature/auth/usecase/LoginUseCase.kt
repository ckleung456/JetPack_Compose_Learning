package com.example.feature.auth.usecase

import com.example.auth.data.AuthRemoteRepository
import com.example.auth.data.DeviceIdRepository
import com.example.auth.model.AuthError
import com.example.auth.model.AuthField
import com.example.domain.ErrorExcept
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.AuthValidation
import com.example.feature.auth.model.domain.LoginInput
import com.example.feature.auth.model.domain.StagedSignIn
import com.example.shared.lib.FlowUseCase
import com.example.shared.lib.getOrThrow
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * Checks the credentials with the server and stages the session (see [StagedSignIn]); [CompleteSignInUseCase]
 * activates it. Fails with [AuthError.Validation] for a malformed email or empty password, before any network call.
 */
@ViewModelScoped
class LoginUseCase @Inject constructor(
    private val remote: AuthRemoteRepository,
    private val deviceIds: DeviceIdRepository,
    private val offer: BiometricOfferRule,
) : FlowUseCase<LoginInput, StagedSignIn, StagedSignIn>() {

    override suspend fun flowWork(input: LoginInput): Flow<StagedSignIn> = flow {
        val email = AuthValidation.normalizeEmail(raw = input.email)
        if (!AuthValidation.isValidEmail(email)) throw ErrorExcept(AuthError.Validation(AuthField.EMAIL))
        if (input.password.isEmpty()) throw ErrorExcept(AuthError.Validation(AuthField.PASSWORD))
        val grant = remote.login(
            email = email,
            password = input.password,
            deviceId = deviceIds.deviceId()
        ).getOrThrow()
        emit(
            StagedSignIn(
                grant = grant,
                email = email,
                offerBiometric = offer.shouldOffer(email)
            )
        )
    }

    override suspend fun onSucceedDataHandling(intermediate: StagedSignIn) =
        UseCaseOutputWithStatus.Success(intermediate)
}
