package com.example.feature.country.assistant

import com.example.domain.assistant.AppDestination
import com.example.feature.country.api.CountryAssistantContract.CLEAR_SEARCH
import com.example.feature.country.api.CountryAssistantContract.OPEN
import com.example.feature.country.api.CountryAssistantContract.PARAM_NAME
import com.example.feature.country.api.CountryAssistantContract.PARAM_QUERY
import com.example.feature.country.api.CountryAssistantContract.SEARCH
import com.example.domain.assistant.AssistantFunctionSpec
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.AssistantSkill
import com.example.domain.assistant.ParamSpec
import com.example.domain.assistant.ParamType
import com.example.feature.country.R
import javax.inject.Inject

/** What the assistant can do on the Countries screen. */
class CountryAssistantSkill @Inject constructor() : AssistantSkill {

    override val functions: List<AssistantFunctionSpec> = listOf(
        AssistantFunctionSpec(
            id = SEARCH,
            destination = AppDestination.COUNTRIES,
            title = AssistantMessage.Resource(R.string.assistant_fn_search_countries),
            examples = listOf(
                "search countries {query}",
                "find countries starting with {query}",
                "look up a country named {query}",
                "which countries start with {query}",
                "search for country {query}",
                "filter countries by {query}",
            ),
            params = listOf(
                ParamSpec(PARAM_QUERY, ParamType.FreeText, AssistantMessage.Resource(R.string.assistant_prompt_country_query))
            ),
        ),
        AssistantFunctionSpec(
            id = CLEAR_SEARCH,
            destination = AppDestination.COUNTRIES,
            title = AssistantMessage.Resource(R.string.assistant_fn_clear_country_search),
            examples = listOf("clear the search", "clear country search", "reset the countries search", "show all countries"),
        ),
        AssistantFunctionSpec(
            id = OPEN,
            destination = AppDestination.COUNTRIES,
            title = AssistantMessage.Resource(R.string.assistant_fn_open_country),
            examples = listOf(
                "open country {name}",
                "show me {name}",
                "tell me about {name}",
                "details for {name}",
                "open {name}",
                "info about the country {name}",
            ),
            params = listOf(
                ParamSpec(PARAM_NAME, ParamType.EntityName, AssistantMessage.Resource(R.string.assistant_prompt_country_name))
            ),
        ),
    )
}

