package com.example.feature.assistant.nlu

import com.example.domain.assistant.AppDestination
import com.example.feature.assistant.TestSkill
import com.example.feature.assistant.domain.GlobalAssistantSkill
import com.example.feature.assistant.testCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FtsIntentResolverTest {
    private val resolver = FtsIntentResolver(testCatalog(), ResolverConfig())

    private fun execute(text: String, context: AppDestination? = null) =
        (resolver.resolve(text, context) as? Resolution.Execute)?.command
            ?: error("\"$text\" was not executed: ${resolver.resolve(text, context)}")

    @Test
    fun `resolves a function and its values`() {
        val command = execute("look for businesses starting with ab")
        assertEquals(TestSkill.SEARCH_THINGS, command.functionId)
        assertEquals(AppDestination.BUSINESS, command.destination)
        assertEquals(mapOf("query" to "ab"), command.args)
    }

    @Test
    fun `opens a section named in many ways`() {
        listOf("open business", "take me to yelp", "go to the businesses page", "opne buisness").forEach {
            val command = execute(it, AppDestination.COUNTRIES)
            assertEquals(it, GlobalAssistantSkill.OPEN_FEATURE, command.functionId)
            assertEquals(it, mapOf(GlobalAssistantSkill.PARAM_DESTINATION to "business"), command.args)
        }
    }

    @Test
    fun `the current screen breaks ties between features`() {
        assertEquals(TestSkill.OPEN_THING, execute("open zebrano", AppDestination.DOORDASH).functionId)
    }

    @Test
    fun `asks for a missing value, then fills it from the answer`() {
        val ask = resolver.resolve("search businesses", null) as Resolution.AskParam
        assertEquals(PendingParam(TestSkill.SEARCH_THINGS, emptyMap(), "query"), ask.pending)

        val filled = resolver.fill(ask.pending, "\"golden boy\".") as Resolution.Execute
        assertEquals(mapOf("query" to "golden boy"), filled.command.args)
    }

    @Test
    fun `fills a choice from its synonyms and asks again for a wrong answer`() {
        val pending = PendingParam(TestSkill.PAINT, emptyMap(), "color")
        assertEquals(mapOf("color" to "red"), (resolver.fill(pending, "crimson") as Resolution.Execute).command.args)
        assertEquals(Resolution.AskParam(pending), resolver.fill(pending, "green"))
    }

    @Test
    fun `runs a chosen function with the values in the original text`() {
        val result = resolver.resolveFor(TestSkill.OPEN_THING, "open zebrano") as Resolution.Execute
        assertEquals(mapOf("name" to "zebrano"), result.command.args)
        assertEquals(Resolution.Unrecognized, resolver.resolveFor("nope", "open zebrano"))
    }

    @Test
    fun `asks which one when two functions fit equally`() {
        val result = resolver.resolve("open zebrano", null)
        assertTrue("$result", result is Resolution.Clarify)
    }

    @Test
    fun `gives up on text it cannot place`() {
        listOf("", "asdf qwerty", "the weather tomorrow").forEach {
            assertEquals(it, Resolution.Unrecognized, resolver.resolve(it, AppDestination.BUSINESS))
        }
    }

    @Test
    fun `tells requests from answers`() {
        assertTrue(resolver.looksLikeRequest("find kebab"))
        assertTrue(resolver.looksLikeRequest("go back"))
        assertFalse(resolver.looksLikeRequest("golden boy"))
        assertFalse(resolver.looksLikeRequest("pizza"))
    }
}
