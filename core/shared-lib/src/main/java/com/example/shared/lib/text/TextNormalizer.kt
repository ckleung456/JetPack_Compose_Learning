package com.example.shared.lib.text

import java.text.Normalizer
import java.util.Locale

/**
 * Turns free text into a canonical form for matching: lowercase, no accents, no apostrophes ("Tony's" -> "tonys"),
 * every other non-alphanumeric character replaced by a space, and single spaces between words.
 */
object TextNormalizer {
    private val combiningMarks = Regex("\\p{Mn}+")
    private val apostrophes = Regex("['‘’ʼ`]")
    private val nonAlphanumeric = Regex("[^a-z0-9]+")

    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(combiningMarks, "")
            .lowercase(Locale.ROOT)
            .replace(apostrophes, "")
            .replace(nonAlphanumeric, " ")
            .trim()

    /** [normalize]d words. */
    fun tokens(text: String): List<String> = normalize(text).split(' ').filter { it.isNotEmpty() }
}
