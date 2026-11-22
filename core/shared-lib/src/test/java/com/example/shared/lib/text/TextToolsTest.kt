package com.example.shared.lib.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextNormalizerTest {
    @Test
    fun `lowercases, strips accents, apostrophes and punctuation`() {
        assertEquals("tonys cafe pizza", TextNormalizer.normalize("  Tony’s CAFÉ -- Pizza!! "))
    }

    @Test
    fun `tokens drops empty words`() {
        assertEquals(listOf("open", "business"), TextNormalizer.tokens("Open,   business?"))
    }

    @Test
    fun `blank text normalizes to empty`() {
        assertEquals("", TextNormalizer.normalize(" ?! "))
        assertTrue(TextNormalizer.tokens("...").isEmpty())
    }
}

class LightStemmerTest {
    private fun assertSameStem(vararg words: String) {
        val stems = words.map(LightStemmer::stem).toSet()
        assertEquals("stems of ${words.toList()}: $stems", 1, stems.size)
    }

    @Test
    fun `word forms share a stem`() {
        assertSameStem("country", "countries")
        assertSameStem("business", "businesses")
        assertSameStem("search", "searching", "searched", "searches")
        assertSameStem("like", "liked", "likes", "liking")
        assertSameStem("restaurant", "restaurants")
        assertSameStem("start", "starting", "starts", "started")
        assertSameStem("place", "places")
        assertSameStem("brewery", "breweries")
        assertSameStem("run", "running")
    }

    @Test
    fun `keeps short words, numbers and double l`() {
        assertEquals("bar", LightStemmer.stem("bar"))
        assertEquals("1000", LightStemmer.stem("1000"))
        assertEquals("call", LightStemmer.stem("called"))
        assertEquals("status", LightStemmer.stem("status"))
    }
}

class EditDistanceTest {
    @Test
    fun `counts edits including adjacent swaps`() {
        assertEquals(0, EditDistance.damerauLevenshtein("open", "open"))
        assertEquals(1, EditDistance.damerauLevenshtein("opne", "open"))
        assertEquals(1, EditDistance.damerauLevenshtein("busines", "business"))
        assertEquals(2, EditDistance.damerauLevenshtein("buisnes", "business"))
        assertEquals(4, EditDistance.damerauLevenshtein("", "beer"))
    }

    @Test
    fun `similarity is scaled by the longer string`() {
        assertEquals(1.0, EditDistance.similarity("", ""), 0.0)
        assertEquals(0.75, EditDistance.similarity("opne", "open"), 1e-9)
    }
}

class FuzzyMatcherTest {
    private data class Place(val name: String, val code: String? = null)

    private val places = listOf(
        Place("Tony's Pizza Napoletana"),
        Place("Golden Boy Pizza"),
        Place("Kebab House"),
        Place("Canada", code = "CA"),
        Place("Cambodia", code = "KH"),
    )

    private fun find(query: String) = FuzzyMatcher.find(query, places) { listOf(it.name, it.code) }

    @Test
    fun `exact match beats everything, ignoring case and punctuation`() {
        assertEquals(Place("Canada", "CA"), find("CANADA!").match)
    }

    @Test
    fun `secondary keys match too`() {
        assertEquals(Place("Cambodia", "KH"), find("kh").match)
    }

    @Test
    fun `prefix and partial word matches`() {
        assertEquals(Place("Tony's Pizza Napoletana"), find("tonys pizza").match)
        assertEquals(Place("Tony's Pizza Napoletana"), find("tony").match)
        assertEquals(Place("Golden Boy Pizza"), find("golden pizza").match)
    }

    @Test
    fun `small typos still match`() {
        assertEquals(Place("Kebab House"), find("kebap house").match)
        assertEquals(Place("Canada", "CA"), find("canda").match)
    }

    @Test
    fun `no match returns the closest alternatives`() {
        val result = find("pizzeria")
        assertNull(result.match)
        assertTrue(result.alternatives.isNotEmpty())
        assertTrue(result.alternatives.all { "Pizza" in it.name })
    }

    @Test
    fun `unrelated or blank query matches nothing`() {
        assertNull(find("zzzzzz").match)
        assertNull(find("  ").match)
        assertTrue(FuzzyMatcher.rank(" ", places) { listOf(it.name) }.isEmpty())
    }

    @Test
    fun `ranking is ordered by score`() {
        val ranked = FuzzyMatcher.rank("pizza", places) { listOf(it.name) }
        assertEquals(ranked.sortedByDescending { it.score }, ranked)
        assertTrue(ranked.take(2).all { "Pizza" in it.item.name })
    }
}
