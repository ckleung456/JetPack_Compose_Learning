package com.example.feature.assistant.appfunctions

import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionSerializable
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import androidx.appfunctions.AppFunctionAppUnknownException
import com.example.domain.assistant.AssistantOutcomeStatus
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * The result of an assistant function.
 *
 * @property message What the app did, in the user's language, e.g. "Searching businesses for "ab"."
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AssistantFunctionResult(val message: String)

/**
 * Lets system agents (e.g. Gemini) drive the app through the same functions as the in-app assistant chat.
 * The KSP compiler generates the concrete `AssistantAppFunctionService` and its schema XML from this class.
 *
 * - **Actions** (open, search, filter, like, …) open their section and act on it once its list has loaded, so the
 *   app should be open. If it isn't, the request waits until the app is next opened and the call times out.
 * - **Data** (`findBusinesses`, `findCountries`, `findRestaurants`) read the features' shared data through their
 *   API query interfaces, return structured results, and work with the app closed.
 */
@RequiresApi(36)
@AndroidEntryPoint
@AppFunctionServiceEntryPoint(
    serviceName = "AssistantAppFunctionService",
    appFunctionXmlFileName = "assistant_app_function_service",
)
abstract class BaseAssistantAppFunctionService : AppFunctionService() {
    @Inject
    internal lateinit var functions: AssistantAppFunctions

    /**
     * Opens a section of the app.
     *
     * @param feature The section: "countries", "doordash", "business", "videos" or "settings" (synonyms like "restaurants", "yelp" or "clips" work).
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun openFeature(feature: String): AssistantFunctionResult = call { functions.openFeature(feature) }

    /**
     * Opens Countries and searches countries by name, code or capital.
     *
     * @param query Text to search for, e.g. "ca".
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun searchCountries(query: String): AssistantFunctionResult = call { functions.searchCountries(query) }

    /**
     * Opens the detail page of a country.
     *
     * @param name The country's name, code or capital, e.g. "Canada"; small typos are fine.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun openCountry(name: String): AssistantFunctionResult = call { functions.openCountry(name) }

    /**
     * Opens Business and searches nearby pizza and beer places by name.
     *
     * @param query Text the business name should contain, e.g. "ab".
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun searchBusinesses(query: String): AssistantFunctionResult = call { functions.searchBusinesses(query) }

    /**
     * Opens Business and shows only one kind of place.
     *
     * @param category "pizza", "beer" or "all".
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun filterBusinesses(category: String): AssistantFunctionResult = call { functions.filterBusinesses(category) }

    /**
     * Opens Business at an address, shows the places matching a name and kind, and returns a reply listing them.
     *
     * @param address A street address or place to search near, e.g. "1 Market St, San Francisco".
     * @param query Text the business name must contain, e.g. "ab"; empty for any name.
     * @param category "pizza", "beer" or "all"; empty means all.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun findBusinessesAt(address: String, query: String, category: String): AssistantFunctionResult =
        call { functions.findBusinessesAt(address, query, category) }

    /**
     * Opens Business and searches near a new address.
     *
     * @param address A street address or place, e.g. "1 Market St, San Francisco".
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun setBusinessAddress(address: String): AssistantFunctionResult = call { functions.setBusinessAddress(address) }

    /**
     * Opens the detail page of a nearby business.
     *
     * @param name The business name, e.g. "Tony's Pizza"; partial names and small typos are fine.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun openBusiness(name: String): AssistantFunctionResult = call { functions.openBusiness(name) }

    /**
     * Likes or unlikes a nearby business.
     *
     * @param name The business name.
     * @param liked true to like it, false to unlike it.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun setBusinessLiked(name: String, liked: Boolean): AssistantFunctionResult =
        call { functions.setBusinessLiked(name, liked) }

    /**
     * Opens the detail page of a DoorDash restaurant.
     *
     * @param name The restaurant name; partial names and small typos are fine.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun openRestaurant(name: String): AssistantFunctionResult = call { functions.openRestaurant(name) }

    /**
     * Likes or unlikes a DoorDash restaurant.
     *
     * @param name The restaurant name.
     * @param liked true to like it, false to unlike it.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun setRestaurantLiked(name: String, liked: Boolean): AssistantFunctionResult =
        call { functions.setRestaurantLiked(name, liked) }

    /**
     * Opens the short-video feed.
     *
     * @param autoplay "on" or "off" to also save whether videos start on their own; blank keeps the saved setting.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun openVideos(autoplay: String): AssistantFunctionResult = call { functions.openVideos(autoplay) }

    /**
     * Turns video autoplay on or off for the short-video feed.
     *
     * @param enabled Whether videos start on their own.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun setVideoAutoplay(enabled: Boolean): AssistantFunctionResult = call { functions.setVideoAutoplay(enabled) }

    /**
     * Switches between using the local relay server (sign in, chat with others) and running without it. Switching
     * to no server signs out on this device. Fails if the server can't be reached.
     *
     * @param mode "server" or "local".
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun setServerMode(mode: String): AssistantFunctionResult = call { functions.setServerMode(mode) }

    /**
     * Reloads a section's list.
     *
     * @param feature "business" or "doordash".
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun refresh(feature: String): AssistantFunctionResult = call { functions.refresh(feature) }

    /**
     * Does what the user asked in their own words, like the in-app assistant chat. Handles anything the other
     * functions do, plus compound requests such as "open business then show only beer".
     *
     * @param text The user's request, e.g. "help me look for businesses starting with ab".
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun handleAssistantRequest(text: String): AssistantFunctionResult = call { functions.handleRequest(text) }

    // region Data: read-only, answered without opening the app

    /**
     * Finds nearby pizza and beer places by name. Works without opening the app.
     *
     * @param query Text the business name should contain, e.g. "ab"; empty for all businesses.
     * @param category "all", "pizza" or "beer"; empty for all.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun findBusinesses(query: String, category: String): BusinessSearchInfo =
        guarded { functions.findBusinesses(query, category).toInfo() }

    /**
     * Finds countries by name, code or capital. Works without opening the app.
     *
     * @param query Text to match, e.g. "ca"; empty for all countries.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun findCountries(query: String): CountrySearchInfo =
        guarded { CountrySearchInfo(functions.findCountries(query).map { it.toInfo() }) }

    /**
     * Finds nearby DoorDash restaurants by name, with whether the user liked each. Works without opening the app.
     *
     * @param query Text the restaurant name should contain; empty for all restaurants.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun findRestaurants(query: String): RestaurantSearchInfo =
        guarded { RestaurantSearchInfo(functions.findRestaurants(query).map { it.toInfo() }) }

    // endregion

    private inline fun call(block: () -> String): AssistantFunctionResult = guarded { AssistantFunctionResult(message = block()) }

    /** Runs [block], turning an [AssistantFunctionException] into the matching AppFunction exception. */
    private inline fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (e: AssistantFunctionException) {
        throw when (e.status) {
            AssistantOutcomeStatus.INVALID_ARGUMENT -> AppFunctionInvalidArgumentException(e.message)
            AssistantOutcomeStatus.NOT_FOUND -> AppFunctionElementNotFoundException(e.message)
            else -> AppFunctionAppUnknownException(e.message)
        }
    }
}
