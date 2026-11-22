package com.example.feature.country.api

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand

/** The assistant functions the Countries feature offers: their ids and parameter names. */
object CountryAssistantContract {
    const val SEARCH = "search_countries"
    const val CLEAR_SEARCH = "clear_country_search"
    const val OPEN = "open_country"

    const val PARAM_QUERY = "query"
    const val PARAM_NAME = "name"
}

/** A typed Countries assistant call. [toCommand] and [from] are the only places its arguments are named. */
sealed interface CountryRequest {
    val functionId: String
    val args: Map<String, String>

    fun toCommand(): AssistantCommand = AssistantCommand(functionId, AppDestination.COUNTRIES, args)

    data class Search(val query: String) : CountryRequest {
        override val functionId get() = CountryAssistantContract.SEARCH
        override val args get() = mapOf(CountryAssistantContract.PARAM_QUERY to query)
    }

    data object ClearSearch : CountryRequest {
        override val functionId get() = CountryAssistantContract.CLEAR_SEARCH
        override val args get() = emptyMap<String, String>()
    }

    data class Open(val name: String) : CountryRequest {
        override val functionId get() = CountryAssistantContract.OPEN
        override val args get() = mapOf(CountryAssistantContract.PARAM_NAME to name)
    }

    companion object {
        fun from(command: AssistantCommand): CountryRequest? = with(CountryAssistantContract) {
            when (command.functionId) {
                SEARCH -> command.arg(PARAM_QUERY)?.let(::Search)
                CLEAR_SEARCH -> ClearSearch
                OPEN -> command.arg(PARAM_NAME)?.let(::Open)
                else -> null
            }
        }
    }
}
