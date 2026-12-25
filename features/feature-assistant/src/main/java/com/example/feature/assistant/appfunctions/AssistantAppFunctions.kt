package com.example.feature.assistant.appfunctions

import android.content.Context
import com.example.domain.DataError
import com.example.domain.Error
import com.example.domain.Result
import com.example.domain.assistant.AppDestination
import com.example.feature.business.api.BusinessQueries
import com.example.feature.business.api.BusinessSearchResult
import com.example.feature.country.api.CountryQueries
import com.example.feature.country.api.CountrySummary
import com.example.feature.doordash.api.RestaurantQueries
import com.example.feature.doordash.api.RestaurantSummary
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantOutcome
import com.example.domain.assistant.AssistantOutcomeStatus
import com.example.feature.assistant.domain.AssistantActionExecutor
import com.example.feature.assistant.domain.AssistantEngine
import com.example.feature.assistant.domain.GlobalAssistantSkill
import com.example.feature.business.api.BusinessAssistantContract
import com.example.feature.business.api.BusinessCategoryChoice
import com.example.feature.business.api.BusinessRequest
import com.example.feature.country.api.CountryRequest
import com.example.feature.doordash.api.DoordashRequest
import com.example.feature.video.api.VideoAutoplayChoice
import com.example.feature.video.api.VideoRequest
import com.example.feature.auth.api.AuthAssistantContract
import com.example.feature.auth.api.AuthRequest
import com.example.feature.auth.api.ServerModeChoice
import com.example.presentation.model.asString
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** A function call that could not run, mapped by the AppFunction service to the matching AppFunction exception. */
class AssistantFunctionException(val status: AssistantOutcomeStatus, override val message: String) : Exception(message)

/**
 * The AppFunction surface of the assistant, kept free of the AppFunctions library so it can be unit tested on any
 * API level.
 *
 * Data functions read the features' shared data through their API query interfaces and need no screen.
 *
 * Calls are built from the features' typed API requests (`BusinessRequest.Search(query)`), never from raw ids or
 * argument names. They run through the same [AssistantActionExecutor] as the in-app chat. A successful call
 * returns the assistant's reply text; a failed call throws [AssistantFunctionException].
 */
@Singleton
class AssistantAppFunctions @Inject constructor(
    @ApplicationContext private val context: Context,
    private val executor: AssistantActionExecutor,
    private val engine: AssistantEngine,
    private val businessQueries: BusinessQueries,
    private val countryQueries: CountryQueries,
    private val restaurantQueries: RestaurantQueries,
) {
    // region Data: read-only, answered from the features' shared data without opening any screen

    /** Nearby businesses whose name contains [query]; [category] is "all", "pizza" or "beer" (blank means all). */
    suspend fun findBusinesses(query: String, category: String): BusinessSearchResult {
        val choice = if (category.isBlank()) BusinessCategoryChoice.ALL else BusinessCategoryChoice.fromArg(category.trim().lowercase())
            ?: throw AssistantFunctionException(AssistantOutcomeStatus.INVALID_ARGUMENT, "category must be \"all\", \"pizza\" or \"beer\"")
        return businessQueries.findBusinesses(query, choice).orThrow()
    }

    /** Countries whose name, code or capital contains [query]. */
    suspend fun findCountries(query: String): List<CountrySummary> = countryQueries.findCountries(query).orThrow()

    /** Nearby DoorDash restaurants whose name contains [query]. */
    suspend fun findRestaurants(query: String): List<RestaurantSummary> = restaurantQueries.findRestaurants(query).orThrow()

    private fun <T> Result<T, Error>.orThrow(): T = when (this) {
        is Result.Success -> data
        is Result.Error -> throw AssistantFunctionException(
            AssistantOutcomeStatus.FAILED,
            (error as? DataError)?.message ?: "The data couldn't be loaded"
        )
    }

    // endregion

    // region Actions: run through the executor, like the in-app chat

    suspend fun openFeature(feature: String) = run(
        AssistantCommand(GlobalAssistantSkill.OPEN_FEATURE, destination = null, args = mapOf(GlobalAssistantSkill.PARAM_DESTINATION to feature))
    )

    suspend fun searchCountries(query: String) = run(CountryRequest.Search(query).toCommand())

    suspend fun openCountry(name: String) = run(CountryRequest.Open(name).toCommand())

    suspend fun searchBusinesses(query: String) = run(BusinessRequest.Search(query).toCommand())

    /**
     * [category] may be an exact value ("beer") or any word for one ("Breweries"). Exact values use the typed
     * request; other words go through the contract's names, and the executor normalizes them to an option.
     */
    suspend fun filterBusinesses(category: String) = run(
        BusinessCategoryChoice.fromArg(category.trim().lowercase())
            ?.let { BusinessRequest.Filter(it).toCommand() }
            ?: AssistantCommand(
                BusinessAssistantContract.FILTER, AppDestination.BUSINESS,
                mapOf(BusinessAssistantContract.PARAM_CATEGORY to category)
            )
    )

    /**
     * Searches at [address], narrowed by [query] (blank = any name) and [category] (blank = all; exact values or any
     * word for one, as in [filterBusinesses]), and returns the reply listing the matches.
     */
    suspend fun findBusinessesAt(address: String, query: String, category: String): String {
        val exact = if (category.isBlank()) BusinessCategoryChoice.ALL else BusinessCategoryChoice.fromArg(category.trim().lowercase())
        return run(
            exact?.let { BusinessRequest.Find(address, query.trim(), it).toCommand() }
                ?: AssistantCommand(
                    BusinessAssistantContract.FIND, AppDestination.BUSINESS,
                    buildMap {
                        put(BusinessAssistantContract.PARAM_ADDRESS, address)
                        if (query.isNotBlank()) put(BusinessAssistantContract.PARAM_QUERY, query.trim())
                        put(BusinessAssistantContract.PARAM_CATEGORY, category)
                    }
                )
        )
    }

    suspend fun setBusinessAddress(address: String) = run(BusinessRequest.SetAddress(address).toCommand())

    suspend fun openBusiness(name: String) = run(BusinessRequest.Open(name).toCommand())

    suspend fun setBusinessLiked(name: String, liked: Boolean) = run(BusinessRequest.SetLiked(name, liked).toCommand())

    suspend fun openRestaurant(name: String) = run(DoordashRequest.Open(name).toCommand())

    suspend fun setRestaurantLiked(name: String, liked: Boolean) = run(DoordashRequest.SetLiked(name, liked).toCommand())

    /**
     * Opens the video feed. [autoplay] is "on" or "off" (saved as the autoplay setting); blank keeps the setting.
     */
    suspend fun openVideos(autoplay: String): String {
        val choice = autoplay.trim().lowercase().takeIf { it.isNotEmpty() }?.let {
            VideoAutoplayChoice.fromArg(it)
                ?: throw AssistantFunctionException(AssistantOutcomeStatus.INVALID_ARGUMENT, "autoplay must be \"on\", \"off\" or blank")
        }
        return run(VideoRequest.OpenFeed(choice?.enabled).toCommand())
    }

    /** Saves whether feed videos start on their own. */
    suspend fun setVideoAutoplay(enabled: Boolean) = run(VideoRequest.SetAutoplay(enabled).toCommand())

    /** [mode]: "server" or "local"; anything else is an invalid argument. */
    suspend fun setServerMode(mode: String) = run(
        ServerModeChoice.fromArg(mode.trim().lowercase())?.let { AuthRequest.SetServerMode(it).toCommand() }
            ?: AssistantCommand(AuthAssistantContract.SET_SERVER_MODE, AppDestination.SETTINGS, mapOf(AuthAssistantContract.PARAM_MODE to mode))
    )

    /** Refreshes a section's list: "business" or "doordash". */
    suspend fun refresh(feature: String): String {
        val command = when (feature.trim().lowercase()) {
            "business" -> BusinessRequest.Refresh.toCommand()
            "doordash" -> DoordashRequest.Refresh.toCommand()
            else -> throw AssistantFunctionException(AssistantOutcomeStatus.INVALID_ARGUMENT, "Only \"business\" and \"doordash\" can be refreshed")
        }
        return run(command)
    }

    /** Runs a request in the user's own words, exactly as if typed into the in-app chat. */
    suspend fun handleRequest(text: String): String {
        if (text.isBlank()) throw AssistantFunctionException(AssistantOutcomeStatus.INVALID_ARGUMENT, "The request is empty")
        val turn = engine.handle(text)
        val reply = turn.replies.joinToString(" ") { it.asString(context) }
        val failed = turn.outcomes.firstOrNull { !it.isSuccess }
        if (failed != null) throw AssistantFunctionException(failed.status, reply)
        return reply
    }

    // endregion

    private suspend fun run(command: AssistantCommand): String {
        val outcome = executor.execute(command)
        return outcome.text().also { if (!outcome.isSuccess) throw AssistantFunctionException(outcome.status, it) }
    }

    private fun AssistantOutcome.text(): String = message?.asString(context) ?: status.name
}
