package com.example.shared.lib

import com.example.domain.Error
import com.example.domain.ErrorExcept
import com.example.domain.Result

/**
 * The value of a repository [Result], or its error thrown as [ErrorExcept]. Inside [FlowUseCase.flowWork] this turns
 * back into a `Failed` output carrying that same typed error, so use cases can be written top to bottom.
 */
fun <T, E : Error> Result<T, E>.getOrThrow(): T = when (this) {
    is Result.Success -> data
    is Result.Error -> throw ErrorExcept(error)
}
