package com.example.feature.chat.usecase

import com.example.feature.chat.model.domain.ChatConnection
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.domain.ConnectionState
import com.example.feature.chat.module.domain.ChatRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject

@ViewModelScoped
class ObserveConnectionUseCase @Inject constructor(
    private val repository: ChatRepository,
) : FlowUseCase<Unit, ChatConnection, ChatConnection>() {

    override suspend fun flowWork(input: Unit): Flow<ChatConnection> =
        repository.connectionState.map { state ->
            ChatConnection(
                isOnline = state == ConnectionState.CONNECTED,
                isInsecure = state == ConnectionState.INSECURE,
            )
        }.distinctUntilChanged()

    override suspend fun onSucceedDataHandling(intermediate: ChatConnection) =
        UseCaseOutputWithStatus.Success(intermediate)
}
