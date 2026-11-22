package com.example.feature.assistant.nlu

import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantFunctionSpec
import com.example.domain.assistant.AssistantMessage
import com.example.domain.assistant.CommonParams
import com.example.domain.assistant.ParamSpec
import com.example.domain.assistant.ParamType
import com.example.feature.assistant.TestSkill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Bm25IndexTest {
    private val index = Bm25Index(
        listOf(
            "a" to listOf("open", "business"),
            "a" to listOf("open", "business", "page", "now"),
            "b" to listOf("refresh", "business"),
            "c" to listOf("open", "country"),
        )
    )

    @Test
    fun `rare terms count more than common ones`() {
        val scores = index.search(listOf("refresh", "open"))
        assertTrue(scores.getValue("b").score > scores.getValue("c").score)
    }

    @Test
    fun `a key scores as its best document and reports the matched terms`() {
        val match = index.search(listOf("open", "business")).getValue("a")
        assertEquals(setOf("open", "business"), match.matchedTerms)
        // The short, fully covered document wins over the longer one.
        val longOnly = Bm25Index(listOf("a" to listOf("open", "business", "page", "now"))).search(listOf("open", "business"))
        assertTrue(match.score > longOnly.getValue("a").score)
    }

    @Test
    fun `keys with no matching term are left out`() {
        assertEquals(setOf("a", "c"), index.search(listOf("open")).keys)
        assertTrue(index.search(listOf("weather")).isEmpty())
        assertTrue(index.contains("country"))
        assertTrue(!index.contains("weather"))
    }
}

class TextAnalyzerTest {
    private val analyzer = TextAnalyzer(vocabulary = setOf("starting", "places"))

    @Test
    fun `maps synonyms to canonical words and stems`() {
        val tokens = analyzer.analyze("Show me the Places").tokens
        assertEquals(listOf("open", "me", "the", "business"), tokens.map { it.canonical })
        assertEquals(listOf("open", null, null, "business"), tokens.map { it.term })
    }

    @Test
    fun `fixes typos close to one known word but leaves short words and unknown names alone`() {
        assertEquals(listOf("open", "business"), analyzer.analyze("opne buisness").tokens.map { it.canonical })
        assertEquals("starting", analyzer.analyze("startng").tokens.single().text)
        assertEquals(listOf("ab", "zebrano"), analyzer.analyze("ab zebrano").tokens.map { it.text })
    }

    @Test
    fun `merges phrases and drops filler`() {
        assertEquals(listOf("help"), analyzer.analyze("What can you do?").tokens.map { it.canonical })
        assertEquals(listOf("open", "restaurant"), analyzer.analyze("I would like to open door dash").tokens.map { it.canonical })
        assertEquals(listOf("search", "business", "currentlocation"), analyzer.analyze("find places near me").tokens.map { it.canonical })
        assertEquals(listOf("search", "business"), analyzer.analyze("help me find businesses").tokens.map { it.canonical })
        assertEquals(listOf("help", "me"), analyzer.analyze("help me").tokens.map { it.text })
    }

    @Test
    fun `raw spans keep the user's spelling`() {
        val text = analyzer.analyze("open Tony's Pizza!")
        assertEquals("Tony's Pizza", text.rawSpan(1, 2))
    }
}

class SlotExtractorTest {
    private val analyzer = TextAnalyzer(vocabulary = emptySet())
    private val slots = SlotExtractor(analyzer)
    private val search = TestSkill.functions.first { it.id == TestSkill.SEARCH_THINGS }
    private val open = TestSkill.functions.first { it.id == TestSkill.OPEN_THING }
    private val paint = TestSkill.functions.first { it.id == TestSkill.PAINT }
    private val address = AssistantFunctionSpec(
        id = "address", destination = null, title = AssistantMessage.Text("a"), examples = listOf("set address {address}"),
        params = listOf(ParamSpec("address", ParamType.Address, AssistantMessage.Text("?")))
    )
    private val like = AssistantFunctionSpec(
        id = "like", destination = null, title = AssistantMessage.Text("l"), examples = listOf("like {name}"),
        params = listOf(
            ParamSpec("name", ParamType.EntityName, AssistantMessage.Text("?")),
            ParamSpec("liked", CommonParams.liked, AssistantMessage.Text("?"), required = false),
        )
    )

    /** Two text values and a choice, like "find {category} near {address} with {query}". */
    private val find = AssistantFunctionSpec(
        id = "find", destination = null, title = AssistantMessage.Text("f"), examples = listOf("find near {address} with {query}"),
        params = listOf(
            ParamSpec("address", ParamType.Address, AssistantMessage.Text("?")),
            ParamSpec("query", ParamType.FreeText, AssistantMessage.Text("?"), required = false),
            ParamSpec("color", (paint.params.single().type as ParamType.Choice), AssistantMessage.Text("?"), required = false),
        )
    )

    private fun extract(spec: AssistantFunctionSpec, text: String) = slots.extract(spec, analyzer.analyze(text))

    @Test
    fun `takes the value after the most specific cue`() {
        assertEquals(mapOf("query" to "ab"), extract(search, "look for business starting with ab"))
        assertEquals(mapOf("query" to "Tony's"), extract(search, "find places named Tony's"))
    }

    @Test
    fun `ignores a cue that follows a value word`() {
        assertEquals(mapOf("query" to "bank of america"), extract(search, "search bank of america"))
    }

    @Test
    fun `falls back to what is left after intent words`() {
        assertEquals(mapOf("name" to "Golden Boy Pizza"), extract(open, "open the restaurant Golden Boy Pizza please"))
        assertEquals(emptyMap<String, String>(), extract(open, "open the restaurant"))
    }

    @Test
    fun `quoted text wins`() {
        assertEquals(mapOf("query" to "for you"), extract(search, "search businesses \"for you\""))
    }

    @Test
    fun `choices match synonyms in declared order`() {
        assertEquals(mapOf("color" to "blue"), extract(paint, "paint it navy"))
        assertEquals(mapOf("name" to "zero zero", "liked" to "false"), extract(like, "remove zero zero from favorites"))
        assertEquals(mapOf("name" to "zero zero", "liked" to "true"), extract(like, "heart zero zero"))
    }

    @Test
    fun `addresses need a cue`() {
        assertEquals(mapOf("address" to "1 Main St, Springfield"), extract(address, "change the address to 1 Main St, Springfield."))
        assertEquals(emptyMap<String, String>(), extract(address, "search ab"))
    }

    @Test
    fun `several text values are read by cue, each up to the next value's cue`() {
        assertEquals(mapOf("address" to "1 Market St", "query" to "ab"), extract(find, "find places at location 1 Market St with ab"))
        assertEquals(mapOf("address" to "1 Market St", "query" to "ab"), extract(find, "find places starting with ab near 1 Market St"))
        assertEquals(
            mapOf("address" to "Main St", "query" to "tony", "color" to "red"),
            extract(find, "find crimson places around Main St named \"tony\"")
        )
    }

    @Test
    fun `weak cues stay inside a value, and a value with no cue comes before the first cue`() {
        assertEquals(mapOf("address" to "Bank of America", "query" to "ab"), extract(find, "find near Bank of America with ab"))
        assertEquals(mapOf("address" to "1 Main St", "query" to "ab"), extract(find, "find ab places near 1 Main St"))
        assertEquals(mapOf("color" to "blue"), extract(find, "find navy places"))
    }

    @Test
    fun `counts values that swallow another kind of value's cue`() {
        assertEquals(1, slots.foreignCueCount(search, mapOf("query" to "ab at 1 Market St")))
        assertEquals(1, slots.foreignCueCount(address, mapOf("address" to "Union Square with ab")))
        // A cue at either end, a weak cue, or "in"/"to" inside a name isn't another value.
        assertEquals(0, slots.foreignCueCount(search, mapOf("query" to "pizza near")))
        assertEquals(0, slots.foreignCueCount(address, mapOf("address" to "Bank of America")))
        assertEquals(0, slots.foreignCueCount(search, mapOf("query" to "Pizza in the Park")))
        assertEquals(0, slots.foreignCueCount(find, mapOf("address" to "1 Market St", "query" to "ab")))
    }

    @Test
    fun `normalizes a choice from any of its words`() {
        val color = paint.params.single().type as ParamType.Choice
        assertEquals("red", slots.normalizeChoice(color, "Crimson"))
        assertEquals("blue", slots.normalizeChoice(color, "BLUE"))
        assertNull(slots.normalizeChoice(color, "green"))
    }
}

class AssistantArgumentValidatorTest {
    private val validator = AssistantArgumentValidator()
    private val paint = TestSkill.functions.first { it.id == TestSkill.PAINT }
    private val search = TestSkill.functions.first { it.id == TestSkill.SEARCH_THINGS }

    @Test
    fun `normalizes choices and trims text`() {
        val (command, problem) = validator.validate(paint, AssistantCommand(TestSkill.PAINT, null, mapOf("color" to " Navy ")))
        assertNull(problem)
        assertEquals(mapOf("color" to "blue"), command!!.args)
        assertEquals(paint.destination, command.destination)
        assertEquals(mapOf("query" to "ab"), validator.validate(search, AssistantCommand(TestSkill.SEARCH_THINGS, null, mapOf("query" to "  ab "))).first!!.args)
    }

    @Test
    fun `reports missing and invalid values`() {
        assertTrue(validator.validate(search, AssistantCommand(TestSkill.SEARCH_THINGS, null, mapOf("query" to " "))).second is ArgumentProblem.Missing)
        assertTrue(validator.validate(paint, AssistantCommand(TestSkill.PAINT, null, mapOf("color" to "green"))).second is ArgumentProblem.NotAnOption)
    }
}
