package com.example.myapplication.assistant

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AppDestination.BUSINESS
import com.example.domain.assistant.AppDestination.COUNTRIES
import com.example.domain.assistant.AppDestination.DOORDASH
import com.example.domain.assistant.AppDestination.VIDEO
import com.example.feature.assistant.domain.AssistantCatalog
import com.example.feature.assistant.domain.GlobalAssistantSkill
import com.example.feature.assistant.nlu.FtsIntentResolver
import com.example.feature.assistant.nlu.Resolution
import com.example.feature.assistant.nlu.ResolverConfig
import com.example.feature.business.api.BusinessAssistantContract
import com.example.feature.business.assistant.BusinessAssistantSkill
import com.example.feature.country.api.CountryAssistantContract
import com.example.feature.country.assistant.CountryAssistantSkill
import com.example.feature.doordash.api.DoordashAssistantContract
import com.example.feature.doordash.assistant.DoordashAssistantSkill
import com.example.feature.auth.assistant.AuthAssistantSkill
import com.example.feature.auth.api.AuthAssistantContract
import com.example.feature.video.api.VideoAssistantContract
import com.example.feature.video.assistant.VideoAssistantSkill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * How the assistant understands real sentences, run against the real catalog (every feature's skill, as the app's
 * Hilt set has them). Each case is a sentence, the screen it is said on, and the function and values expected.
 */
class AssistantGoldenTest {
    private val catalog = AssistantCatalog(
        setOf(GlobalAssistantSkill(), CountryAssistantSkill(), BusinessAssistantSkill(), DoordashAssistantSkill(), VideoAssistantSkill(), AuthAssistantSkill())
    )
    private val resolver = FtsIntentResolver(catalog, ResolverConfig())

    private data class Case(
        val text: String,
        val context: AppDestination?,
        val functionId: String,
        val args: Map<String, String> = emptyMap(),
    )

    private fun case(text: String, context: AppDestination?, functionId: String, vararg args: Pair<String, String>) =
        Case(text, context, functionId, args.toMap())

    private val g = GlobalAssistantSkill
    private val c = CountryAssistantContract
    private val b = BusinessAssistantContract
    private val d = DoordashAssistantContract
    private val v = VideoAssistantContract
    private val a = AuthAssistantContract

    private val executeCases = listOf(
        // Opening sections: many verbs, synonyms, typos, from any screen
        case("open business", COUNTRIES, g.OPEN_FEATURE, g.PARAM_DESTINATION to "business"),
        case("Open Business", DOORDASH, g.OPEN_FEATURE, g.PARAM_DESTINATION to "business"),
        case("navigate to business", COUNTRIES, g.OPEN_FEATURE, g.PARAM_DESTINATION to "business"),
        case("go to the businesses page", null, g.OPEN_FEATURE, g.PARAM_DESTINATION to "business"),
        case("take me to yelp", COUNTRIES, g.OPEN_FEATURE, g.PARAM_DESTINATION to "business"),
        case("opne buisness", COUNTRIES, g.OPEN_FEATURE, g.PARAM_DESTINATION to "business"),
        case("show me the countries", BUSINESS, g.OPEN_FEATURE, g.PARAM_DESTINATION to "countries"),
        case("switch to countries tab", DOORDASH, g.OPEN_FEATURE, g.PARAM_DESTINATION to "countries"),
        case("go to restaurants", COUNTRIES, g.OPEN_FEATURE, g.PARAM_DESTINATION to "doordash"),
        case("take me to door dash please", BUSINESS, g.OPEN_FEATURE, g.PARAM_DESTINATION to "doordash"),
        case("open doordash", null, g.OPEN_FEATURE, g.PARAM_DESTINATION to "doordash"),
        case("I'd like to see the countries", BUSINESS, g.OPEN_FEATURE, g.PARAM_DESTINATION to "countries"),
        case("go back", BUSINESS, g.GO_BACK),
        case("back", COUNTRIES, g.GO_BACK),
        case("help", null, g.HELP),
        case("what can you do?", COUNTRIES, g.HELP),

        // The user's example, and other business searches from any screen
        case("help me look for business starting with ab", COUNTRIES, b.SEARCH, b.PARAM_QUERY to "ab"),
        case("help me look for business starting with ab", DOORDASH, b.SEARCH, b.PARAM_QUERY to "ab"),
        case("find businesses named Tony's", COUNTRIES, b.SEARCH, b.PARAM_QUERY to "Tony's"),
        case("search businesses kebab", null, b.SEARCH, b.PARAM_QUERY to "kebab"),
        case("search yelp for golden boy", COUNTRIES, b.SEARCH, b.PARAM_QUERY to "golden boy"),
        case("look for places called \"Zero Zero\"", COUNTRIES, b.SEARCH, b.PARAM_QUERY to "Zero Zero"),
        case("which businesses start with b?", DOORDASH, b.SEARCH, b.PARAM_QUERY to "b"),
        case("search ab", BUSINESS, b.SEARCH, b.PARAM_QUERY to "ab"),
        case("find tony", BUSINESS, b.SEARCH, b.PARAM_QUERY to "tony"),

        // Business filters
        case("show only beer", BUSINESS, b.FILTER, b.PARAM_CATEGORY to "beer"),
        case("show only beer places", COUNTRIES, b.FILTER, b.PARAM_CATEGORY to "beer"),
        case("only pizza", BUSINESS, b.FILTER, b.PARAM_CATEGORY to "pizza"),
        case("filter by breweries", COUNTRIES, b.FILTER, b.PARAM_CATEGORY to "beer"),
        case("show pizza places", DOORDASH, b.FILTER, b.PARAM_CATEGORY to "pizza"),
        case("show all places", BUSINESS, b.FILTER, b.PARAM_CATEGORY to "all"),
        case("just show the bars", BUSINESS, b.FILTER, b.PARAM_CATEGORY to "beer"),

        // Business address and location
        case("change the address to 1 Market St, San Francisco", BUSINESS, b.SET_ADDRESS, b.PARAM_ADDRESS to "1 Market St, San Francisco"),
        case("set my location to Union Square", COUNTRIES, b.SET_ADDRESS, b.PARAM_ADDRESS to "Union Square"),
        case("search near 500 Howard Street", BUSINESS, b.SET_ADDRESS, b.PARAM_ADDRESS to "500 Howard Street"),
        case("use my current location", BUSINESS, b.USE_CURRENT_LOCATION),

        // Find at an address, with a name and/or category: values read by cue, in any order
        case("find business at location 1 Market St with ab", COUNTRIES, b.FIND, b.PARAM_ADDRESS to "1 Market St", b.PARAM_QUERY to "ab"),
        case("find business of pizza at location 500 Howard Street", DOORDASH, b.FIND, b.PARAM_ADDRESS to "500 Howard Street", b.PARAM_CATEGORY to "pizza"),
        case("find beer places near Union Square", BUSINESS, b.FIND, b.PARAM_ADDRESS to "Union Square", b.PARAM_CATEGORY to "beer"),
        case("look for pizza near 1 Main St named tony", COUNTRIES, b.FIND, b.PARAM_ADDRESS to "1 Main St", b.PARAM_QUERY to "tony", b.PARAM_CATEGORY to "pizza"),
        case("find businesses starting with ab at 1 Market St", null, b.FIND, b.PARAM_ADDRESS to "1 Market St", b.PARAM_QUERY to "ab"),
        case("find businesses near Bank of America with gol", BUSINESS, b.FIND, b.PARAM_ADDRESS to "Bank of America", b.PARAM_QUERY to "gol"),
        case("show me bars around Mission St called zeit", COUNTRIES, b.FIND, b.PARAM_ADDRESS to "Mission St", b.PARAM_QUERY to "zeit", b.PARAM_CATEGORY to "beer"),
        case("find places near me", COUNTRIES, b.USE_CURRENT_LOCATION),
        case("use gps", BUSINESS, b.USE_CURRENT_LOCATION),

        // Refresh, by screen or by name
        case("refresh", BUSINESS, b.REFRESH),
        case("reload", DOORDASH, d.REFRESH),
        case("refresh the business list", COUNTRIES, b.REFRESH),
        case("reload restaurants", COUNTRIES, d.REFRESH),

        // Opening a business or restaurant by name
        case("open Tony's Pizza", BUSINESS, b.OPEN, b.PARAM_NAME to "Tony's Pizza"),
        case("show details for golden boy pizza", BUSINESS, b.OPEN, b.PARAM_NAME to "golden boy pizza"),
        case("open the business Zero Zero", COUNTRIES, b.OPEN, b.PARAM_NAME to "Zero Zero"),
        case("tell me about Kebab House", BUSINESS, b.OPEN, b.PARAM_NAME to "Kebab House"),
        case("open restaurant Chipotle", COUNTRIES, d.OPEN, d.PARAM_NAME to "Chipotle"),
        case("open Chipotle", DOORDASH, d.OPEN, d.PARAM_NAME to "Chipotle"),
        case("show me Chipotle restaurant", BUSINESS, d.OPEN, d.PARAM_NAME to "Chipotle"),

        // Likes
        case("like Tony's Pizza", BUSINESS, b.SET_LIKED, b.PARAM_NAME to "Tony's Pizza", b.PARAM_LIKED to "true"),
        case("add golden boy to my favorites", BUSINESS, b.SET_LIKED, b.PARAM_NAME to "golden boy", b.PARAM_LIKED to "true"),
        case("unlike Tony's Pizza", BUSINESS, b.SET_LIKED, b.PARAM_NAME to "Tony's Pizza", b.PARAM_LIKED to "false"),
        case("remove zero zero from favorites", BUSINESS, b.SET_LIKED, b.PARAM_NAME to "zero zero", b.PARAM_LIKED to "false"),
        case("heart the business Kebab House", COUNTRIES, b.SET_LIKED, b.PARAM_NAME to "Kebab House", b.PARAM_LIKED to "true"),
        case("like the restaurant Chipotle", COUNTRIES, d.SET_LIKED, d.PARAM_NAME to "Chipotle", d.PARAM_LIKED to "true"),
        case("like Chipotle", DOORDASH, d.SET_LIKED, d.PARAM_NAME to "Chipotle", d.PARAM_LIKED to "true"),
        case("unlike chipotle", DOORDASH, d.SET_LIKED, d.PARAM_NAME to "chipotle", d.PARAM_LIKED to "false"),

        // Countries
        case("find countries starting with ca", BUSINESS, c.SEARCH, c.PARAM_QUERY to "ca"),
        case("search countries can", null, c.SEARCH, c.PARAM_QUERY to "can"),
        case("look up a country named Japan", DOORDASH, c.SEARCH, c.PARAM_QUERY to "Japan"),
        case("search ab", COUNTRIES, c.SEARCH, c.PARAM_QUERY to "ab"),
        case("search for 'new'", COUNTRIES, c.SEARCH, c.PARAM_QUERY to "new"),
        case("serach contries startng with ger", BUSINESS, c.SEARCH, c.PARAM_QUERY to "ger"),
        case("clear the search", COUNTRIES, c.CLEAR_SEARCH),
        case("show all countries", BUSINESS, c.CLEAR_SEARCH),
        case("open Canada", COUNTRIES, c.OPEN, c.PARAM_NAME to "Canada"),
        case("tell me about the country Japan", BUSINESS, c.OPEN, c.PARAM_NAME to "Japan"),
        case("open country Brazil", DOORDASH, c.OPEN, c.PARAM_NAME to "Brazil"),
        case("details for France", COUNTRIES, c.OPEN, c.PARAM_NAME to "France"),

        // Videos: open the feed, optionally choosing autoplay (which is saved), or just set autoplay
        case("open videos", COUNTRIES, g.OPEN_FEATURE, g.PARAM_DESTINATION to "videos"),
        case("play videos", BUSINESS, g.OPEN_FEATURE, g.PARAM_DESTINATION to "videos"),
        case("take me to the clips", null, g.OPEN_FEATURE, g.PARAM_DESTINATION to "videos"),
        case("watch reels", DOORDASH, g.OPEN_FEATURE, g.PARAM_DESTINATION to "videos"),
        case("open videos without autoplay", COUNTRIES, v.OPEN_FEED, v.PARAM_AUTOPLAY to "off"),
        case("play videos with autoplay", BUSINESS, v.OPEN_FEED, v.PARAM_AUTOPLAY to "on"),
        case("show me videos with auto play off", null, v.OPEN_FEED, v.PARAM_AUTOPLAY to "off"),
        case("watch clips with no autoplay", DOORDASH, v.OPEN_FEED, v.PARAM_AUTOPLAY to "off"),
        case("turn off autoplay", VIDEO, v.SET_AUTOPLAY, v.PARAM_AUTOPLAY to "off"),
        case("turn on video autoplay", COUNTRIES, v.SET_AUTOPLAY, v.PARAM_AUTOPLAY to "on"),
        case("disable autoplay", null, v.SET_AUTOPLAY, v.PARAM_AUTOPLAY to "off"),
        case("autoplay on", VIDEO, v.SET_AUTOPLAY, v.PARAM_AUTOPLAY to "on"),

        // Settings and the server mode
        case("open settings", COUNTRIES, g.OPEN_FEATURE, g.PARAM_DESTINATION to "settings"),
        case("show the settings", VIDEO, g.OPEN_FEATURE, g.PARAM_DESTINATION to "settings"),
        case("switch to local mode", COUNTRIES, a.SET_SERVER_MODE, a.PARAM_MODE to "local"),
        case("use server mode", null, a.SET_SERVER_MODE, a.PARAM_MODE to "server"),
        case("turn off server mode", BUSINESS, a.SET_SERVER_MODE, a.PARAM_MODE to "local"),
        case("switch to offline mode", VIDEO, a.SET_SERVER_MODE, a.PARAM_MODE to "local"),

        // Held out: written after tuning, to check the resolver generalizes
        case("could you show me pizza places", BUSINESS, b.FILTER, b.PARAM_CATEGORY to "pizza"),
        case("show beer", BUSINESS, b.FILTER, b.PARAM_CATEGORY to "beer"),
        case("find kebab places", COUNTRIES, b.SEARCH, b.PARAM_QUERY to "kebab"),
        case("find businesses with name pizza hut", DOORDASH, b.SEARCH, b.PARAM_QUERY to "pizza hut"),
        case("open the restaurant called Chipotle", COUNTRIES, d.OPEN, d.PARAM_NAME to "Chipotle"),
        case("search japan", COUNTRIES, c.SEARCH, c.PARAM_QUERY to "japan"),
        case("open japan", COUNTRIES, c.OPEN, c.PARAM_NAME to "japan"),
        case("favorite golden boy", BUSINESS, b.SET_LIKED, b.PARAM_NAME to "golden boy", b.PARAM_LIKED to "true"),
        case("please open the doordash tab", COUNTRIES, g.OPEN_FEATURE, g.PARAM_DESTINATION to "doordash"),
        case("change location to 1 Main St", COUNTRIES, b.SET_ADDRESS, b.PARAM_ADDRESS to "1 Main St"),
        case("Show me details about Golden Boy Pizza", BUSINESS, b.OPEN, b.PARAM_NAME to "Golden Boy Pizza"),
        case("navigate to countries", DOORDASH, g.OPEN_FEATURE, g.PARAM_DESTINATION to "countries"),
    )

    @Test
    fun `understands every golden sentence`() {
        val failures = executeCases.mapNotNull { case ->
            val resolution = resolver.resolve(case.text, case.context)
            val command = (resolution as? Resolution.Execute)?.command
            val defaults = catalog.find(case.functionId)!!.params.mapNotNull { p -> p.defaultValue?.let { p.name to it } }.toMap()
            val expected = defaults + case.args
            if (command?.functionId == case.functionId && command.args == expected) null
            else "\"${case.text}\" on ${case.context}: expected ${case.functionId} $expected, got $resolution"
        }
        if (failures.isNotEmpty()) fail("${failures.size} of ${executeCases.size} sentences misunderstood:\n" + failures.joinToString("\n"))
    }

    @Test
    fun `asks for a missing value instead of guessing`() {
        listOf(
            "search businesses" to b.SEARCH,
            "find countries" to c.SEARCH,
            "change the address" to b.SET_ADDRESS,
        ).forEach { (text, functionId) ->
            val resolution = resolver.resolve(text, null)
            assertTrue("\"$text\" -> $resolution", resolution is Resolution.AskParam)
            assertEquals(functionId, (resolution as Resolution.AskParam).pending.functionId)
        }
    }

    @Test
    fun `asks which one when a sentence fits several features equally`() {
        // Liking by name with no feature named, from a screen without likes: business or restaurant?
        val resolution = resolver.resolve("like Tony's", COUNTRIES)
        assertTrue("$resolution", resolution is Resolution.Clarify)
        val ids = (resolution as Resolution.Clarify).candidates.map { it.id }
        assertTrue(ids.containsAll(listOf(b.SET_LIKED, d.SET_LIKED)))
    }

    @Test
    fun `gives up on sentences it cannot place`() {
        listOf("", "   ", "asdf qwerty", "the weather tomorrow", "42").forEach { text ->
            assertEquals("\"$text\"", Resolution.Unrecognized, resolver.resolve(text, BUSINESS))
        }
    }

    @Test
    fun `every function is reachable from its own examples`() {
        catalog.functions.forEach { spec ->
            // The first example with each placeholder filled: a choice with its first option, text with a made-up name.
            val example = spec.examples.first().replace(Regex("\\{(\\w+)\\}")) { match ->
                val type = spec.param(match.groupValues[1])?.type
                (type as? com.example.domain.assistant.ParamType.Choice)?.options?.keys?.first() ?: "zebrano"
            }
            val resolution = resolver.resolve(example, spec.destination)
            val id = when (resolution) {
                is Resolution.Execute -> resolution.command.functionId
                is Resolution.AskParam -> resolution.pending.functionId
                is Resolution.Clarify -> resolution.candidates.first().id
                Resolution.Unrecognized -> null
            }
            assertEquals("\"$example\" for ${spec.id}", spec.id, id)
        }
    }
}
