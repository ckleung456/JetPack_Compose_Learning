package com.example.feature.business.api

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.CommonParams

/** Which places a Business filter shows. [argValue] is how it travels in an [AssistantCommand]. */
enum class BusinessCategoryChoice(val argValue: String) {
    ALL("all"), PIZZA("pizza"), BEER("beer");

    companion object {
        fun fromArg(value: String?): BusinessCategoryChoice? = entries.firstOrNull { it.argValue == value }
    }
}

/**
 * The assistant functions the Business feature offers: their ids and parameter names. Other modules (the
 * assistant's AppFunction layer, other features) build calls with [BusinessRequest] instead of raw strings.
 */
object BusinessAssistantContract {
    const val SEARCH = "search_businesses"
    /** Search at an address, optionally narrowed by name and category, and report what matched. */
    const val FIND = "find_businesses"
    const val FILTER = "filter_businesses"
    const val SET_ADDRESS = "set_business_address"
    const val USE_CURRENT_LOCATION = "use_current_location"
    const val REFRESH = "refresh_businesses"
    const val OPEN = "open_business"
    const val SET_LIKED = "set_business_liked"

    const val PARAM_QUERY = "query"
    const val PARAM_CATEGORY = "category"
    const val PARAM_ADDRESS = "address"
    const val PARAM_NAME = "name"
    const val PARAM_LIKED = "liked"
}

/** A typed Business assistant call. [toCommand] and [from] are the only places its arguments are named. */
sealed interface BusinessRequest {
    val functionId: String
    val args: Map<String, String>

    fun toCommand(): AssistantCommand = AssistantCommand(functionId, AppDestination.BUSINESS, args)

    data class Search(val query: String) : BusinessRequest {
        override val functionId get() = BusinessAssistantContract.SEARCH
        override val args get() = mapOf(BusinessAssistantContract.PARAM_QUERY to query)
    }

    /**
     * Moves the search to [address], shows [category] places whose name contains [query] (blank = any name), and reports
     * the matches.
     */
    data class Find(
        val address: String,
        val query: String = "",
        val category: BusinessCategoryChoice = BusinessCategoryChoice.ALL,
    ) : BusinessRequest {
        override val functionId get() = BusinessAssistantContract.FIND
        override val args get() = buildMap {
            put(BusinessAssistantContract.PARAM_ADDRESS, address)
            if (query.isNotBlank()) put(BusinessAssistantContract.PARAM_QUERY, query)
            put(BusinessAssistantContract.PARAM_CATEGORY, category.argValue)
        }
    }

    data class Filter(val category: BusinessCategoryChoice) : BusinessRequest {
        override val functionId get() = BusinessAssistantContract.FILTER
        override val args get() = mapOf(BusinessAssistantContract.PARAM_CATEGORY to category.argValue)
    }

    data class SetAddress(val address: String) : BusinessRequest {
        override val functionId get() = BusinessAssistantContract.SET_ADDRESS
        override val args get() = mapOf(BusinessAssistantContract.PARAM_ADDRESS to address)
    }

    data object UseCurrentLocation : BusinessRequest {
        override val functionId get() = BusinessAssistantContract.USE_CURRENT_LOCATION
        override val args get() = emptyMap<String, String>()
    }

    data object Refresh : BusinessRequest {
        override val functionId get() = BusinessAssistantContract.REFRESH
        override val args get() = emptyMap<String, String>()
    }

    data class Open(val name: String) : BusinessRequest {
        override val functionId get() = BusinessAssistantContract.OPEN
        override val args get() = mapOf(BusinessAssistantContract.PARAM_NAME to name)
    }

    data class SetLiked(val name: String, val liked: Boolean) : BusinessRequest {
        override val functionId get() = BusinessAssistantContract.SET_LIKED
        override val args get() = mapOf(
            BusinessAssistantContract.PARAM_NAME to name,
            BusinessAssistantContract.PARAM_LIKED to if (liked) CommonParams.LIKED_TRUE else CommonParams.LIKED_FALSE,
        )
    }

    companion object {
        /** The request a validated command stands for; `null` if it is not a Business call or a value is missing. */
        fun from(command: AssistantCommand): BusinessRequest? = with(BusinessAssistantContract) {
            when (command.functionId) {
                SEARCH -> command.arg(PARAM_QUERY)?.let(::Search)
                FIND -> command.arg(PARAM_ADDRESS)?.let { address ->
                    Find(
                        address = address,
                        query = command.arg(PARAM_QUERY).orEmpty(),
                        category = BusinessCategoryChoice.fromArg(command.arg(PARAM_CATEGORY)) ?: BusinessCategoryChoice.ALL,
                    )
                }
                FILTER -> BusinessCategoryChoice.fromArg(command.arg(PARAM_CATEGORY))?.let(::Filter)
                SET_ADDRESS -> command.arg(PARAM_ADDRESS)?.let(::SetAddress)
                USE_CURRENT_LOCATION -> UseCurrentLocation
                REFRESH -> Refresh
                OPEN -> command.arg(PARAM_NAME)?.let(::Open)
                SET_LIKED -> command.arg(PARAM_NAME)?.let { SetLiked(it, liked = command.arg(PARAM_LIKED) != CommonParams.LIKED_FALSE) }
                else -> null
            }
        }
    }
}
