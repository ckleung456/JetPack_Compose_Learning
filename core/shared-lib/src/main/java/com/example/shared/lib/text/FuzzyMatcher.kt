package com.example.shared.lib.text

import kotlin.math.max

/** A candidate and how well it matched, from 0.0 to 1.0. */
data class FuzzyMatch<T>(val item: T, val score: Double)

/**
 * The best match for a name, or none, plus close [alternatives] for "did you mean …?".
 */
data class FuzzyResult<T>(val match: T?, val alternatives: List<T>)

/**
 * Finds an item by a name someone typed or said, forgiving case, accents, punctuation, word order, partial names
 * and small typos. Used by features to resolve "open tonys pizza" against their loaded lists.
 *
 * Scores, best first: exact (1.0), the key starts with the query (0.92), every query word starts a key word (0.88),
 * the key contains the query (0.8), then word-by-word typo similarity (up to 0.75).
 */
object FuzzyMatcher {
    const val DEFAULT_MIN_SCORE = 0.6
    private const val ALTERNATIVE_MIN_SCORE = 0.4

    fun <T> rank(query: String, candidates: Iterable<T>, keys: (T) -> List<String?>): List<FuzzyMatch<T>> {
        val q = TextNormalizer.normalize(query)
        if (q.isEmpty()) return emptyList()
        return candidates
            .map { candidate ->
                val best = keys(candidate)
                    .mapNotNull { key -> key?.let(TextNormalizer::normalize)?.takeIf { it.isNotEmpty() } }
                    .maxOfOrNull { key -> score(q, key) } ?: 0.0
                FuzzyMatch(candidate, best)
            }
            .filter { it.score > 0.0 }
            .sortedByDescending { it.score }
    }

    /**
     * The best candidate scoring at least [minScore]. If the top two tie on an exact match, the first one wins.
     * [maxAlternatives] lists the next-best candidates (or, when nothing matched, the closest ones).
     */
    fun <T> find(
        query: String,
        candidates: Iterable<T>,
        minScore: Double = DEFAULT_MIN_SCORE,
        maxAlternatives: Int = 2,
        keys: (T) -> List<String?>,
    ): FuzzyResult<T> {
        val ranked = rank(query, candidates, keys)
        val match = ranked.firstOrNull()?.takeIf { it.score >= minScore }?.item
        val alternatives = ranked
            .filter { it.item != match && it.score >= ALTERNATIVE_MIN_SCORE }
            .take(maxAlternatives)
            .map { it.item }
        return FuzzyResult(match = match, alternatives = alternatives)
    }

    internal fun score(query: String, key: String): Double {
        if (query == key) return 1.0
        if (key.startsWith(query)) return 0.92
        val queryWords = query.split(' ')
        val keyWords = key.split(' ')
        if (queryWords.all { qw -> keyWords.any { it.startsWith(qw) } }) return 0.88
        if (key.contains(query)) return 0.8
        // Each query word against its closest key word, averaged; scaled below the containment scores.
        val wordSimilarity = queryWords
            .map { qw -> keyWords.maxOf { EditDistance.similarity(qw, it) } }
            .average()
        val wholeSimilarity = EditDistance.similarity(query, key)
        return max(wordSimilarity, wholeSimilarity) * 0.75
    }
}
