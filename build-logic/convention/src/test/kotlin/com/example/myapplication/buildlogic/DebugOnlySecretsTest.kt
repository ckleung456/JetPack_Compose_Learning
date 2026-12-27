package com.example.myapplication.buildlogic

import org.junit.Assert.assertEquals
import org.junit.Test

class DebugOnlySecretsTest {

    @Test
    fun `an empty or missing debug-only secret passes`() {
        assertEquals(emptyList<String>(), nonEmptySecrets(mapOf("YELP_API_TOKEN" to "\"\"")))
        assertEquals(emptyList<String>(), nonEmptySecrets(mapOf("YELP_API_TOKEN" to " \"\" ")))
        assertEquals(emptyList<String>(), nonEmptySecrets(mapOf("YELP_API_TOKEN" to "null")))
        assertEquals(emptyList<String>(), nonEmptySecrets(emptyMap()))
    }

    @Test
    fun `a debug-only secret with a value is reported by name`() {
        assertEquals(listOf("YELP_API_TOKEN"), nonEmptySecrets(mapOf("YELP_API_TOKEN" to "\"abc\"", "OTHER" to "\"x\"")))
    }

    @Test
    fun `other fields are not its business`() {
        assertEquals(emptyList<String>(), nonEmptySecrets(mapOf("YELP_SERVER_ENDPOINT" to "\"https://api.yelp.com/\"")))
    }

    @Test
    fun `quotes around a properties value are dropped`() {
        assertEquals("abc", unquote("\"abc\""))
        assertEquals("abc", unquote("  \" abc \"  "))
        assertEquals("abc", unquote("abc"))
        assertEquals("", unquote("\"\""))
        assertEquals("\"", unquote("\""))
        // The quoted form ends up as the same BuildConfig literal the secrets plugin produced.
        assertEquals("\"abc\"", buildConfigString(unquote("\"abc\"")))
    }

    @Test
    fun `values become Java string literals`() {
        assertEquals("\"abc\"", buildConfigString("abc"))
        assertEquals("\"a\\\"b\\\\c\"", buildConfigString("a\"b\\c"))
        assertEquals("\"\"", buildConfigString(""))
    }
}
