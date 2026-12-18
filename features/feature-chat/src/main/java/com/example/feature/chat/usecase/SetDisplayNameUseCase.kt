package com.example.feature.chat.usecase

import com.example.domain.ErrorExcept
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.module.local.ChatProfileRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * Saves the name others see, trimmed; emits the saved name once. Fails with [ChatError.InvalidDisplayName] when it
 * is blank or longer than [ChatProfileRepository.MAX_NAME_LENGTH].
 */
@ViewModelScoped
class SetDisplayNameUseCase @Inject constructor(
    private val profiles: ChatProfileRepository,
) : FlowUseCase<String, String, String>() {

    override suspend fun flowWork(input: String): Flow<String> = flow {
        val name = input.trim()
        if (name.isEmpty() || name.length > ChatProfileRepository.MAX_NAME_LENGTH) {
            throw ErrorExcept(ChatError.InvalidDisplayName)
        }
        profiles.setDisplayName(name)
        emit(name)
    }

    override suspend fun onSucceedDataHandling(intermediate: String) = UseCaseOutputWithStatus.Success(intermediate)
}
