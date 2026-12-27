package com.example.feature.auth.usecase

import com.example.auth.biometric.BiometricCredentialStore
import com.example.auth.model.AuthGrant
import com.example.auth.model.AuthUser
import com.example.auth.session.SessionManager
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.auth.model.domain.CompleteSignInInput
import com.example.shared.lib.FlowUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * Activates a staged sign in: optionally saves the password for fingerprint sign-in (or remembers that the user
 * declined), then makes it the session, which takes the app past the sign-in screen. A failure to save the
 * fingerprint credential doesn't block signing in.
 */
class CompleteSignInUseCase @Inject constructor(
    private val sessions: SessionManager,
    private val store: BiometricCredentialStore,
) : FlowUseCase<CompleteSignInInput, AuthGrant, AuthUser>() {

    override suspend fun flowWork(input: CompleteSignInInput): Flow<AuthGrant> = flow {
        input.enrollment?.let { store.save(it.challenge, input.staged.email, it.password) }
        if (input.declined) store.setDeclined(declined = true)
        sessions.onSignedIn(grant = input.staged.grant)
        emit(input.staged.grant)
    }

    override suspend fun onSucceedDataHandling(intermediate: AuthGrant) =
        UseCaseOutputWithStatus.Success(intermediate.user)
}
