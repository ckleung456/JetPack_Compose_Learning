package com.example.feature.chat.usecase

import com.example.feature.chat.model.domain.ChatProfile
import com.example.feature.chat.module.local.ChatProfileRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

class ObserveProfileUseCase @Inject constructor(private val profiles: ChatProfileRepository) {
    operator fun invoke(): Flow<ChatProfile> = profiles.profile
}
