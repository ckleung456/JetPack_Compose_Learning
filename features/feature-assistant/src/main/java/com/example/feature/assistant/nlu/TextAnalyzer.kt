package com.example.feature.assistant.nlu

import com.example.shared.lib.text.EditDistance
import com.example.shared.lib.text.LightStemmer
import com.example.shared.lib.text.TextNormalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * One word of an analyzed sentence.
 *
 * @param text the normalized, spelling-corrected word ("startng" -> "starting"), used for cue matching.
 * @param canonical [text] after synonyms ("places" -> "business", "show" -> "open").
 * @param term the stemmed [canonical] used for ranking, or `null` for a stopword.
 * @param rawStart where the word starts in the original text, so values keep the user's own spelling and case.
 * @param rawEnd where the word ends (exclusive) in the original text.
 */
internal data class Token(
    val text: String,
    val canonical: String,
    val term: String?,
    val rawStart: Int,
    val rawEnd: Int,
)

internal class AnalyzedText(val raw: String, val tokens: List<Token>) {
    val terms: List<String> get() = tokens.mapNotNull { it.term }

    /** The user's original text from token [from] to token [to] (inclusive), trimmed of trailing punctuation. */
    fun rawSpan(from: Int, to: Int): String =
        raw.substring(tokens[from].rawStart, tokens[to].rawEnd).trim().trimEnd('.', ',', '!', '?', ';', ':')
}

/**
 * Normalizes, merges phrases, corrects spelling, maps synonyms and stems a sentence, keeping track of where
 * each word came from in the original text.
 */
internal class TextAnalyzer(vocabulary: Set<String>) {
    private val vocabulary: Set<String> = vocabulary + SynonymLexicon.vocabulary
    private val vocabularyByLength: Map<Int, List<String>> = this.vocabulary.groupBy { it.length }
    private val corrections = ConcurrentHashMap<String, String>()

    fun analyze(raw: String): AnalyzedText {
        val words = Regex("\\S+").findAll(raw).flatMap { match ->
            TextNormalizer.tokens(match.value).map { RawWord(it, match.range.first, match.range.last + 1) }
        }.toList()
        val merged = mergePhrases(words)
        val tokens = merged.map { word ->
            val corrected = correct(word.text)
            val canonical = SynonymLexicon.canonical(corrected)
            val term = if (canonical in SynonymLexicon.stopwords) null else stem(canonical)
            Token(corrected, canonical, term, word.start, word.end)
        }
        return AnalyzedText(raw, tokens)
    }

    /** The stemmed canonical form of one word, as used in [Token.term]. */
    fun termOf(word: String): String = stem(SynonymLexicon.canonical(TextNormalizer.normalize(word)))

    private fun stem(canonical: String) =
        if (canonical in SynonymLexicon.canonicalWords) canonical else LightStemmer.stem(canonical)

    private fun mergePhrases(words: List<RawWord>): List<RawWord> {
        val out = mutableListOf<RawWord>()
        var i = 0
        while (i < words.size) {
            val phrase = SynonymLexicon.phrases.firstOrNull { (seq, _) ->
                i + seq.size <= words.size && seq.indices.all { words[i + it].text == seq[it] }
            }
            if (phrase == null) {
                out += words[i++]
                continue
            }
            val (seq, replacement) = phrase
            if (replacement != null) out += RawWord(replacement, words[i].start, words[i + seq.size - 1].end)
            i += seq.size
        }
        // "help me find x": "help me" is filler when more words follow; alone it asks for help.
        if (out.size > 2 && out[0].text == "help" && out[1].text == "me") return out.drop(2)
        return out
    }

    /**
     * Fixes a misspelled word if it is close to exactly one known word: one edit for words of 4–7 letters,
     * two for longer words. Four-letter words are only fixed for swapped letters. Shorter words and numbers are
     * left alone, so values like "ab" are never changed.
     */
    private fun correct(word: String): String {
        if (word.length < 4 || word in vocabulary || word.any { it.isDigit() }) return word
        return corrections.getOrPut(word) {
            if (word.length == 4) {
                // Four-letter words are often names ("bank" is not "back"), so only fix swapped letters ("opne").
                return@getOrPut vocabularyByLength[4].orEmpty().singleOrNull { isAdjacentSwap(word, it) } ?: word
            }
            val maxEdits = if (word.length >= 8) 2 else 1
            val candidates = (word.length - maxEdits..word.length + maxEdits)
                .flatMap { vocabularyByLength[it].orEmpty() }
                .map { it to EditDistance.damerauLevenshtein(word, it) }
                .filter { it.second <= maxEdits }
            val best = candidates.minOfOrNull { it.second } ?: return@getOrPut word
            val closest = candidates.filter { it.second == best }.map { it.first }.distinct()
            closest.singleOrNull() ?: word
        }
    }

    private fun isAdjacentSwap(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        val diff = a.indices.filter { a[it] != b[it] }
        return diff.size == 2 && diff[1] == diff[0] + 1 && a[diff[0]] == b[diff[1]] && a[diff[1]] == b[diff[0]]
    }

    private data class RawWord(val text: String, val start: Int, val end: Int)
}
