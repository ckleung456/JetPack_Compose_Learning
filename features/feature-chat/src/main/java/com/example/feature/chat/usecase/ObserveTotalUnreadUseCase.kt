package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.module.domain.ChatRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/** Unread messages across all joined rooms; drives the chat button's badge (0 hides it). */
@ViewModelScoped
class ObserveTotalUnreadUseCase @Inject constructor(
    private val repository: ChatRepository,
) : FlowUseCase<Unit, Int, Int>() {

    override suspend fun flowWork(input: Unit): Flow<Int> = repository.observeTotalUnread()

    override suspend fun onSucceedDataHandling(intermediate: Int) =
        UseCaseOutputWithStatus.Success(intermediate.coerceAtLeast(0))
}
