package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** For one-shot use cases (actions that emit once): waits past `Progress` for the `Success` or `Failed` output. */
internal suspend fun <T> Flow<UseCaseOutputWithStatus<T>>.awaitOutcome(): UseCaseOutputWithStatus<T> =
    first { it !is UseCaseOutputWithStatus.Progress }
