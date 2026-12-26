package com.example.feature.auth.usecase

import com.example.auth.model.SessionState
import com.example.auth.session.SessionManager
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.shared.lib.FlowUseCase
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/** Signed in, signed out, or still restoring the stored session after process start. */
class ObserveSessionUseCase @Inject constructor(
    private val sessions: SessionManager,
) : FlowUseCase<Unit, SessionState, SessionState>() {

    override suspend fun flowWork(input: Unit): Flow<SessionState> = sessions.state

    override suspend fun onSucceedDataHandling(intermediate: SessionState) =
        UseCaseOutputWithStatus.Success(intermediate)
}
