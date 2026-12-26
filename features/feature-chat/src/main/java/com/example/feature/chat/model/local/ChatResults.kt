package com.example.feature.chat.model.local

import com.example.domain.ErrorExcept
import com.example.domain.Result
import com.example.feature.chat.model.domain.ChatError

/**
 * The value of a repository [Result], or its [ChatError] thrown as [ErrorExcept], which [com.example.shared.lib.FlowUseCase]
 * turns back into a `Failed` output carrying that same error.
 */
internal fun <T> Result<T, ChatError>.getOrThrow(): T = when (this) {
    is Result.Success -> data
    is Result.Error -> throw ErrorExcept(error)
}
