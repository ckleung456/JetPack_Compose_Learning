package com.example.feature.chat.usecase

import com.example.domain.Result
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.RoomPending
import com.example.feature.chat.model.domain.RoomSearchResultUi
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.model.domain.toUi
import com.example.feature.chat.model.domain.toUiText
import com.example.feature.chat.module.domain.ChatRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * Searches room names on the server; emits once. Each result says whether this device has joined it already.
 *
 * - A blank query finds nothing, without asking the server.
 * - When the server can't answer, it still succeeds with the matching rooms this device has joined, plus the error,
 *   so the screen can show both (like a partial result).
 */
@ViewModelScoped
class SearchRoomsUseCase @Inject constructor(
    private val repository: ChatRepository,
) : FlowUseCase<String, SearchRoomsUseCase.Outcome, RoomSearchResultUi>() {

    /** What the search found, which rooms are joined, and why the server didn't answer (if it didn't). */
    data class Outcome(
        val rooms: List<RoomSummary>,
        val joinedIds: Set<String>,
        val error: ChatError? = null,
    )

    override suspend fun flowWork(input: String): Flow<Outcome> = flow {
        val query = input.trim()
        if (query.isEmpty()) {
            emit(Outcome(rooms = emptyList(), joinedIds = emptySet()))
            return@flow
        }
        val joined = repository.observeRooms().first()
        // A room whose join is still pending isn't joined yet: picking it retries the join.
        val joinedIds = joined.filter { it.pending != RoomPending.JOIN }.map { it.roomId }.toSet()
        when (val result = repository.searchRooms(query)) {
            is Result.Success -> emit(Outcome(result.data, joinedIds))
            is Result.Error -> {
                val local = joined
                    .filter { it.roomName.contains(query, ignoreCase = true) }
                    .map { RoomSummary(it.roomId, it.roomName) }
                emit(Outcome(local, joinedIds, result.error))
            }
        }
    }

    override suspend fun onSucceedDataHandling(intermediate: Outcome) =
        UseCaseOutputWithStatus.Success(
            RoomSearchResultUi(
                results = intermediate.rooms.map { it.toUi(intermediate.joinedIds) }
                    .toImmutableList(),
                error = intermediate.error?.toUiText(),
            )
        )
}
