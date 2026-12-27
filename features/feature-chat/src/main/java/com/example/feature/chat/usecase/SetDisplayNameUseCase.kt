package com.example.feature.chat.usecase

import com.example.auth.mode.AppMode
import com.example.auth.mode.AppModeProvider
import com.example.auth.session.AccountActions
import com.example.domain.ErrorExcept
import com.example.domain.Names
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.module.local.ChatProfileRepository
import com.example.feature.chat.module.local.LocalChatProfileRepository
import com.example.shared.lib.FlowUseCase
import com.example.shared.lib.getOrThrow
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

@ViewModelScoped
class SetDisplayNameUseCase @Inject constructor(
    private val modes: AppModeProvider,
    private val account: AccountActions,
    private val local: LocalChatProfileRepository,
) : FlowUseCase<String, String, String>() {

    override suspend fun flowWork(input: String): Flow<String> = flow {
        val name = Names.clean(input)
        if (name.isEmpty() || name.length > ChatProfileRepository.MAX_NAME_LENGTH) {
            throw ErrorExcept(ChatError.InvalidDisplayName)
        }
        if (modes.mode.first() == AppMode.SERVER) {
            emit(account.updateDisplayName(name).getOrThrow().displayName)
        } else {
            local.setDisplayName(name)
            emit(name)
        }
    }

    override suspend fun onSucceedDataHandling(intermediate: String) =
        UseCaseOutputWithStatus.Success(intermediate)
}
