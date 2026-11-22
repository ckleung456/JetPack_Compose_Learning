package com.example.feature.business.assistant

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantFunctionSpec
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantSkill
import com.example.domain.assistant.CommonParams
import com.example.domain.assistant.ParamSpec
import com.example.domain.assistant.ParamType
import com.example.feature.business.R
import com.example.feature.business.api.BusinessAssistantContract.FILTER
import com.example.feature.business.api.BusinessAssistantContract.FIND
import com.example.feature.business.api.BusinessAssistantContract.OPEN
import com.example.feature.business.api.BusinessAssistantContract.PARAM_ADDRESS
import com.example.feature.business.api.BusinessAssistantContract.PARAM_CATEGORY
import com.example.feature.business.api.BusinessAssistantContract.PARAM_LIKED
import com.example.feature.business.api.BusinessAssistantContract.PARAM_NAME
import com.example.feature.business.api.BusinessAssistantContract.PARAM_QUERY
import com.example.feature.business.api.BusinessAssistantContract.REFRESH
import com.example.feature.business.api.BusinessAssistantContract.SEARCH
import com.example.feature.business.api.BusinessAssistantContract.SET_ADDRESS
import com.example.feature.business.api.BusinessAssistantContract.SET_LIKED
import com.example.feature.business.api.BusinessAssistantContract.USE_CURRENT_LOCATION
import com.example.feature.business.api.BusinessCategoryChoice
import javax.inject.Inject

/** What the assistant can do on the Business screen. */
class BusinessAssistantSkill @Inject constructor() : AssistantSkill {
    companion object {
        /** Keys are [BusinessCategoryChoice.argValue], so the NLU and the API contract always agree. */
        val categoryChoice = ParamType.Choice(
            linkedMapOf(
                BusinessCategoryChoice.PIZZA.argValue to setOf("pizza", "pizzas", "pizzeria", "pizzerias"),
                BusinessCategoryChoice.BEER.argValue to setOf("beer", "beers", "bar", "bars", "brewery", "breweries", "pub", "pubs", "drinks"),
                BusinessCategoryChoice.ALL.argValue to setOf("all", "everything", "both", "every"),
            )
        )
    }

    private fun spec(id: String, title: Int, examples: List<String>, params: List<ParamSpec> = emptyList(), keywords: Set<String> = emptySet()) =
        AssistantFunctionSpec(id, AppDestination.BUSINESS, AssistantMessage.Resource(title), examples, params, keywords)

    private fun param(name: String, type: ParamType, prompt: Int, required: Boolean = true, default: String? = null) =
        ParamSpec(name, type, AssistantMessage.Resource(prompt), required, default)

    override val functions: List<AssistantFunctionSpec> = listOf(
        spec(
            SEARCH, R.string.assistant_fn_search_businesses,
            examples = listOf(
                "search businesses {query}",
                "find businesses starting with {query}",
                "look for places named {query}",
                "search for {query} places",
                "find a business called {query}",
                "which businesses start with {query}",
                "search yelp for {query}",
            ),
            params = listOf(param(PARAM_QUERY, ParamType.FreeText, R.string.assistant_prompt_business_query)),
        ),
        spec(
            FIND, R.string.assistant_fn_find_businesses,
            examples = listOf(
                "find businesses near {address} with {query}",
                "find businesses at location {address} starting with {query}",
                "find {category} near {address}",
                "find businesses of {category} at location {address}",
                "get {category} around {address}",
                "look for {category} around {address} named {query}",
                "show businesses near {address} called {query}",
            ),
            params = listOf(
                param(PARAM_ADDRESS, ParamType.Address, R.string.assistant_prompt_business_address),
                param(PARAM_QUERY, ParamType.FreeText, R.string.assistant_prompt_business_query, required = false),
                param(PARAM_CATEGORY, categoryChoice, R.string.assistant_prompt_business_category, required = false, default = BusinessCategoryChoice.ALL.argValue),
            ),
        ),
        spec(
            FILTER, R.string.assistant_fn_filter_businesses,
            examples = listOf(
                "show only {category}",
                "filter by {category}",
                "show {category} places",
                "only {category}",
                "filter businesses to {category}",
                "just show {category}",
            ),
            params = listOf(param(PARAM_CATEGORY, categoryChoice, R.string.assistant_prompt_business_category)),
        ),
        spec(
            SET_ADDRESS, R.string.assistant_fn_set_business_address,
            examples = listOf(
                "change the address to {address}",
                "set my location to {address}",
                "search near {address}",
                "use address {address}",
                "find places around {address}",
                "set address {address}",
            ),
            params = listOf(param(PARAM_ADDRESS, ParamType.Address, R.string.assistant_prompt_business_address)),
        ),
        spec(
            USE_CURRENT_LOCATION, R.string.assistant_fn_use_current_location,
            examples = listOf(
                "use my current location",
                "use my location",
                "find places near me",
                "search near me",
                "use gps",
                "show businesses where i am",
            ),
        ),
        spec(
            REFRESH, R.string.assistant_fn_refresh_businesses,
            examples = listOf("refresh businesses", "reload the business list", "refresh", "update the places"),
        ),
        spec(
            OPEN, R.string.assistant_fn_open_business,
            examples = listOf(
                "open business {name}",
                "show details for {name}",
                "open {name}",
                "tell me about {name}",
                "show me {name}",
                "open the place called {name}",
            ),
            params = listOf(param(PARAM_NAME, ParamType.EntityName, R.string.assistant_prompt_business_name)),
        ),
        spec(
            SET_LIKED, R.string.assistant_fn_set_business_liked,
            examples = listOf(
                "like {name}",
                "add {name} to favorites",
                "unlike {name}",
                "remove {name} from favorites",
                "heart the business {name}",
                "save {name}",
            ),
            params = listOf(
                param(PARAM_NAME, ParamType.EntityName, R.string.assistant_prompt_business_name),
                param(PARAM_LIKED, CommonParams.liked, R.string.assistant_prompt_business_liked, required = false, default = CommonParams.LIKED_TRUE),
            ),
        ),
    )
}

