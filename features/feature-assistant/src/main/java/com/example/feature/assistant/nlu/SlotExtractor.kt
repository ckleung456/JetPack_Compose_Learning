package com.example.feature.assistant.nlu

import com.example.domain.assistant.AssistantFunctionSpec
import com.example.domain.assistant.ParamSpec
import com.example.domain.assistant.ParamType
import com.example.shared.lib.text.TextNormalizer

/**
 * Pulls parameter values for one function out of an analyzed sentence.
 *
 * - [ParamType.Choice]: the first option (in declared order) with a synonym in the sentence.
 * - Text values ([ParamType.FreeText], [ParamType.EntityName], [ParamType.Address]):
 *   1. a quoted span, `"like this"`;
 *   2. otherwise the words after a cue ("starting with ab", "named Tony's", "address to 1 Main St"), most specific
 *      cue first, but only when nothing but intent words comes before the cue, so "search bank of america" keeps
 *      "bank of america";
 *   3. otherwise (not for addresses) what is left after trimming intent words, stopwords and cue words from both
 *      ends ("open the country Canada" -> "Canada").
 *
 * Text values keep the user's spelling from the original text ("Tony's", not "tonys").
 *
 * A function with two or more text values ("find businesses at {address} with {query}") reads them by cue instead:
 * each value runs from its cue to the next cue of a different value, so "at 1 Market St with ab" gives the address
 * "1 Market St" and the query "ab". Weak cues ("of", "for", "about") don't split there, so "near Bank of America"
 * stays one address. A non-address value with no cue takes the words before the first cue ("find ab places near …").
 */
internal class SlotExtractor(private val analyzer: TextAnalyzer) {

    fun extract(spec: AssistantFunctionSpec, text: AnalyzedText): Map<String, String> {
        val values = LinkedHashMap<String, String>()
        var quoted = quotedSpan(text.raw)
        val segmented = if (spec.params.count { it.type !is ParamType.Choice } >= 2) segmentedValues(spec, text) else null
        for (param in spec.params) {
            val value = when (val type = param.type) {
                is ParamType.Choice -> choiceValue(type, text.tokens)
                else -> if (segmented != null) segmented[param.name] else quoted?.also { quoted = null } ?: textValue(spec, param, text)
            }
            if (!value.isNullOrBlank()) values[param.name] = value
        }
        return values
    }

    /** The option of [choice] that [input] names, e.g. "Breweries" -> "beer"; `null` if none. */
    fun normalizeChoice(choice: ParamType.Choice, input: String): String? {
        val tokens = analyzer.analyze(input).tokens
        if (tokens.isEmpty()) return null
        choice.options.keys.firstOrNull { TextNormalizer.normalize(it) == TextNormalizer.normalize(input) }?.let { return it }
        return choiceValue(choice, tokens)
    }

    private fun choiceValue(choice: ParamType.Choice, tokens: List<Token>): String? =
        choice.options.entries.firstOrNull { (value, synonyms) ->
            val words = (synonyms + value).map { analyzer.termOf(it) to SynonymLexicon.canonical(TextNormalizer.normalize(it)) }
            tokens.any { token -> words.any { (term, canonical) -> token.term == term || token.canonical == canonical } }
        }?.key

    private fun textValue(spec: AssistantFunctionSpec, param: ParamSpec, text: AnalyzedText): String? {
        val tokens = text.tokens
        if (tokens.isEmpty()) return null
        val removable = BooleanArray(tokens.size) { isRemovable(spec, tokens[it]) }
        val cues = if (param.type == ParamType.Address) SynonymLexicon.addressCues else SynonymLexicon.textCues
        for (cue in cues) {
            val at = indexOf(tokens, cue) ?: continue
            if ((0 until at).any { !removable[it] }) continue
            trimmed(text, removable, at + cue.size, tokens.lastIndex)?.let { return it }
        }
        // An address needs a cue ("to", "near", "address …"); otherwise "search ab" would read "ab" as an address.
        if (param.type == ParamType.Address) return null
        return trimmed(text, removable, 0, tokens.lastIndex)
    }

    /** Text values of a multi-value [spec], each read from its cue to the next cue of another value. */
    private fun segmentedValues(spec: AssistantFunctionSpec, text: AnalyzedText): Map<String, String> {
        val tokens = text.tokens
        if (tokens.isEmpty()) return emptyMap()
        val removable = BooleanArray(tokens.size) { isRemovable(spec, tokens[it]) }
        val textParams = spec.params.filter { it.type !is ParamType.Choice }

        // Cue hits left to right, longest cue first at each position ("starting with" over "with").
        data class Hit(val start: Int, val end: Int, val param: ParamSpec)
        val hits = mutableListOf<Hit>()
        var i = 0
        while (i < tokens.size) {
            val hit = textParams
                .flatMap { param -> segmentCues(param).filter { cueAt(tokens, i, it) }.map { Hit(i, i + it.size, param) } }
                .maxByOrNull { it.end - it.start }
            if (hit != null) {
                hits += hit
                i = hit.end
            } else {
                i++
            }
        }

        val values = LinkedHashMap<String, String>()
        var current: ParamSpec? = null
        var start = 0
        fun close(end: Int) {
            val param = current ?: return
            trimmed(text, removable, start, end)?.let { values[param.name] = unquoted(it) }
        }
        for (hit in hits) {
            // A later cue of the same value, or of one already read, is part of the current value.
            if (hit.param == current || hit.param.name in values) continue
            close(hit.start - 1)
            current = hit.param
            start = hit.end
        }
        close(tokens.lastIndex)

        val beforeCues = (hits.firstOrNull()?.start ?: tokens.size) - 1
        textParams.firstOrNull { it.type != ParamType.Address && it.name !in values }?.let { param ->
            trimmed(text, removable, 0, beforeCues)?.let { values[param.name] = unquoted(it) }
        }
        return values
    }

    /**
     * How many of [args]' text values contain a cue that starts a different kind of value, like the search text
     * "ab at 1 Market St" or the address "Union Square with ab": a sign the function took more than its own value.
     */
    fun foreignCueCount(spec: AssistantFunctionSpec, args: Map<String, String>): Int =
        spec.params.count { param ->
            val value = args[param.name]
            if (param.type is ParamType.Choice || value == null) return@count false
            val tokens = analyzer.analyze(value).tokens
            val foreign = if (param.type == ParamType.Address) strongTextCues else STRONG_ADDRESS_CUES
            // Inside the value, with words after it: a leading cue or a trailing word isn't another value.
            (1 until tokens.size).any { at -> foreign.any { cue -> cueAt(tokens, at, cue) && at + cue.size < tokens.size } }
        }

    private val strongTextCues = SynonymLexicon.textCues.filter { it.singleOrNull() !in WEAK_SEGMENT_CUES }

    private fun segmentCues(param: ParamSpec): List<List<String>> =
        if (param.type == ParamType.Address) SynonymLexicon.addressCues
        else SynonymLexicon.textCues.filter { it.singleOrNull() !in WEAK_SEGMENT_CUES }

    private fun cueAt(tokens: List<Token>, at: Int, cue: List<String>): Boolean =
        at + cue.size <= tokens.size && cue.indices.all { tokens[at + it].text == cue[it] }

    private fun unquoted(value: String): String = value.trim('"', '“', '”', ' ').ifBlank { value }

    private fun trimmed(text: AnalyzedText, removable: BooleanArray, from: Int, to: Int): String? {
        var start = from
        var end = to
        while (start <= end && removable[start]) start++
        while (end >= start && removable[end]) end--
        return if (start <= end) text.rawSpan(start, end).ifBlank { null } else null
    }

    private fun indexOf(tokens: List<Token>, cue: List<String>): Int? =
        (0..tokens.size - cue.size).firstOrNull { i -> cue.indices.all { tokens[i + it].text == cue[it] } }

    private fun isRemovable(spec: AssistantFunctionSpec, token: Token): Boolean =
        token.term == null ||
            token.canonical in SynonymLexicon.canonicalWords ||
            token.text in SynonymLexicon.cueWords ||
            token.text in FILLER_VERBS ||
            spec.params.any { param -> (param.type as? ParamType.Choice)?.let { choiceValue(it, listOf(token)) } != null }

    private fun quotedSpan(raw: String): String? =
        QUOTED.find(raw)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }?.trim()

    private companion object {
        /** Verbs that frame a request ("set address to …", "use …") but are never part of a value. */
        val FILLER_VERBS = setOf("set", "change", "use", "make", "put", "add", "get", "give", "start", "begin", "called", "named")
        /** Text cues too common inside names and addresses to end a value there. */
        val WEAK_SEGMENT_CUES = setOf("of", "for", "about")
        /** Address cues that rarely appear inside a name ("to" and "in" do: "Back to Basics", "Pizza in the Park"). */
        val STRONG_ADDRESS_CUES = listOf("at", "near", "around", "location", "address").map { listOf(it) }
        val QUOTED = Regex("\"([^\"]+)\"|“([^”]+)”|(?:^|\\s)'([^']+)'(?=$|[\\s.,!?])")
    }
}
