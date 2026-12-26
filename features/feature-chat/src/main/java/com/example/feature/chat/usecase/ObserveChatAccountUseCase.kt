package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.domain.ChatAccount
import com.example.feature.chat.model.domain.ChatIdentity
import com.example.feature.chat.module.local.ChatProfileRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import javax.inject.Inject

@ViewModelScoped
class ObserveChatAccountUseCase @Inject constructor(
    private val profiles: ChatProfileRepository,
) : FlowUseCase<Unit, ChatAccount, ChatAccount>() {

    override suspend fun flowWork(input: Unit): Flow<ChatAccount> =
        profiles.identity.mapNotNull { identity ->
            when (identity) {
                ChatIdentity.Unavailable -> null
                ChatIdentity.NeedsName -> ChatAccount(
                    displayName = "",
                    needsName = true,
                    canSignOut = false
                )

                is ChatIdentity.Ready ->
                    ChatAccount(
                        identity.profile.displayName,
                        needsName = false,
                        canSignOut = identity.isAccount
                    )
            }
        }

    override suspend fun onSucceedDataHandling(intermediate: ChatAccount) =
        UseCaseOutputWithStatus.Success(intermediate)
}
