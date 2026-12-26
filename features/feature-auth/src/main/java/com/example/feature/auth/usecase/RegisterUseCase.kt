package com.example.feature.auth.usecase

import com.example.auth.data.AuthRemoteRepository
import com.example.auth.data.DeviceIdRepository
import com.example.auth.model.AuthError
import com.example.domain.ErrorExcept
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.AuthValidation
import com.example.feature.auth.model.domain.RegisterInput
import com.example.feature.auth.model.domain.StagedSignIn
import com.example.shared.lib.FlowUseCase
import com.example.shared.lib.getOrThrow
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * Creates an account and stages its session (activated by [CompleteSignInUseCase]). The display name chosen here is
 * the user's name in chat. Fails with [AuthError.Validation] for the first invalid field, before any network call.
 */
@ViewModelScoped
class RegisterUseCase @Inject constructor(
    private val remote: AuthRemoteRepository,
    private val deviceIds: DeviceIdRepository,
    private val offer: BiometricOfferRule,
) : FlowUseCase<RegisterInput, StagedSignIn, StagedSignIn>() {

    override suspend fun flowWork(input: RegisterInput): Flow<StagedSignIn> = flow {
        val email = AuthValidation.normalizeEmail(raw = input.email)
        val name = AuthValidation.cleanDisplayName(raw = input.displayName)
        AuthValidation.firstInvalid(
            email = email,
            password = input.password,
            displayName = name
        )?.let { throw ErrorExcept(AuthError.Validation(it)) }
        val grant =
            remote.register(
                email = email,
                password = input.password,
                displayName = name,
                deviceId = deviceIds.deviceId(),
                idempotencyKey = input.submissionKey
            )
                .getOrThrow()
        emit(
            StagedSignIn(
                grant = grant,
                email = email,
                offerBiometric = offer.shouldOffer(email = email)
            )
        )
    }

    override suspend fun onSucceedDataHandling(intermediate: StagedSignIn) =
        UseCaseOutputWithStatus.Success(intermediate)
}
