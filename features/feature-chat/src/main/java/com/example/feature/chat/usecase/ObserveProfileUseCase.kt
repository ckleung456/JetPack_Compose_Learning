package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.domain.ChatProfile
import com.example.feature.chat.module.local.ChatProfileRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/** This device's chat identity: its user id and the display name (null until the user picks one). */
@ViewModelScoped
class ObserveProfileUseCase @Inject constructor(
    private val profiles: ChatProfileRepository,
) : FlowUseCase<Unit, ChatProfile, ChatProfile>() {

    override suspend fun flowWork(input: Unit): Flow<ChatProfile> = profiles.profile

    override suspend fun onSucceedDataHandling(intermediate: ChatProfile) = UseCaseOutputWithStatus.Success(intermediate)
}
