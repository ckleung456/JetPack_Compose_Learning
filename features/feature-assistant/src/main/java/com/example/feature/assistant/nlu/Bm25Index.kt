package com.example.feature.assistant.nlu

import kotlin.math.ln

/**
 * Okapi BM25 full-text ranking over short documents (here, one per example phrase).
 * Rare terms count more than common ones (idf), repeating a term helps less and less (k1), and long documents
 * are penalized (b).
 *
 * Because the documents are short phrases, each score is also weighted by **coverage**, the share of the
 * document's terms that the query contains. A query that fully explains an example ("open business" vs. the
 * example "open {destination}") beats one that only overlaps a longer example ("show businesses where i am").
 */
internal class Bm25Index<K>(
    documents: List<Pair<K, List<String>>>,
    private val k1: Double = 1.2,
    private val b: Double = 0.75,
    /** How much coverage matters: 0 is plain BM25; 1 scales a half-covered document's score by half. */
    private val coverageWeight: Double = 0.6,
) {
    /** The best-scoring document for a key, and which query terms it matched. */
    data class Match(val score: Double, val matchedTerms: Set<String>)

    private class Doc<K>(val key: K, val termFrequency: Map<String, Int>, val length: Int)

    private val docs: List<Doc<K>> = documents.map { (key, terms) ->
        Doc(key, terms.groupingBy { it }.eachCount(), terms.size)
    }
    private val averageLength: Double = docs.map { it.length }.average().takeIf { !it.isNaN() && it > 0 } ?: 1.0
    private val idf: Map<String, Double> = run {
        val documentFrequency = docs.flatMap { it.termFrequency.keys }.groupingBy { it }.eachCount()
        val n = docs.size.toDouble()
        documentFrequency.mapValues { (_, df) -> ln(1.0 + (n - df + 0.5) / (df + 0.5)) }
    }

    /** Whether any document contains [term]. */
    fun contains(term: String): Boolean = term in idf

    /** The best document match for each key that matched at least one query term. */
    fun search(queryTerms: Collection<String>): Map<K, Match> {
        val terms = queryTerms.toSet()
        val best = HashMap<K, Match>()
        for (doc in docs) {
            val matched = terms.filterTo(HashSet()) { it in doc.termFrequency }
            if (matched.isEmpty()) continue
            val bm25 = matched.sumOf { term -> termScore(term, doc) }
            val coverage = matched.size.toDouble() / doc.termFrequency.size
            val score = bm25 * (1 - coverageWeight + coverageWeight * coverage)
            if (score > (best[doc.key]?.score ?: 0.0)) best[doc.key] = Match(score, matched)
        }
        return best
    }

    private fun termScore(term: String, doc: Doc<K>): Double {
        val tf = doc.termFrequency[term] ?: return 0.0
        val weight = idf[term] ?: return 0.0
        return weight * tf * (k1 + 1) / (tf + k1 * (1 - b + b * doc.length / averageLength))
    }
}
