package com.example.feature.assistant.nlu

import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantCommand
import com.example.domain.assistant.AssistantFunctionSpec
import com.example.domain.assistant.ParamSpec
import com.example.domain.assistant.ParamType
import com.example.feature.assistant.domain.AssistantCatalog
import com.example.shared.lib.text.TextNormalizer
import java.io.Serializable
import javax.inject.Inject
import javax.inject.Singleton

/** What the assistant should do with a sentence. */
sealed interface Resolution {
    /** Run [command]; every required parameter has a value. */
    data class Execute(val command: AssistantCommand) : Resolution

    /** The function is clear but [pending] still needs a value; ask the parameter's prompt. */
    data class AskParam(val pending: PendingParam) : Resolution

    /** Two or more functions fit about equally well; let the user pick. */
    data class Clarify(val candidates: List<AssistantFunctionSpec>) : Resolution

    /** Nothing fits. */
    data object Unrecognized : Resolution
}

/** A function waiting for the value of [missing], with the values found so far. */
data class PendingParam(
    val functionId: String,
    val args: Map<String, String>,
    val missing: String,
) : Serializable

/** Turns what the user typed into a function call. */
interface AssistantIntentResolver {
    /** Resolves [text] as said on the [context] screen (or anywhere, if `null`). */
    fun resolve(text: String, context: AppDestination?): Resolution

    /** Resolves [text] as a call to [functionId], e.g. after the user picked a "did you mean" chip. */
    fun resolveFor(functionId: String, text: String): Resolution

    /** Uses [text] as the answer to the question asked for [pending]. */
    fun fill(pending: PendingParam, text: String): Resolution

    /** Whether [text] reads as a new request (it has an action verb) rather than an answer to a question. */
    fun looksLikeRequest(text: String): Boolean
}

/** Scoring knobs for [FtsIntentResolver], in BM25 score units. */
data class ResolverConfig(
    /** Lowest final score that counts as understood. */
    val minScore: Double = 1.0,
    /** If the runner-up is within this of the best, ask which one was meant. */
    val clarifyMargin: Double = 0.4,
    /** Added when the sentence names the function's feature ("…businesses…"). */
    val destinationBoost: Double = 1.2,
    /** Subtracted when the sentence names a different feature. */
    val otherDestinationPenalty: Double = 2.5,
    /** Added for the current screen's functions when the sentence names no feature. */
    val contextBoost: Double = 0.6,
    /** Added when every required parameter has a value. */
    val slotsFilledBonus: Double = 0.5,
    /** Subtracted when a required parameter is missing. */
    val missingSlotPenalty: Double = 0.5,
    /**
     * Added per optional value the sentence gives, once the required ones are found: a function that takes more of
     * what was said ("find pizza near 1 Main St named tony") fits better than one that takes part of it.
     */
    val optionalSlotBonus: Double = 0.4,
    /**
     * Subtracted per query word the function leaves unexplained: neither in its best example nor part of a value.
     * In "open Tony's Pizza", "tony" makes `filter_businesses(pizza)` lose to `open_business("Tony's Pizza")`.
     */
    val unexplainedTermPenalty: Double = 1.0,
    /**
     * Subtracted per unexplained word that no example uses at all. Unknown words are almost always values (a name,
     * a query), so a function that can't take them as a parameter value very likely isn't what the user meant.
     */
    val unknownTermPenalty: Double = 2.5,
    /** Added per unknown word a function takes into a parameter value: evidence the value belongs to it. */
    val unknownTermInValueCredit: Double = 1.2,
    /**
     * Subtracted per value that swallows another kind of value's cue ("search ab at 1 Market St" read as one search
     * text), so a function that takes the parts separately wins.
     */
    val foreignCuePenalty: Double = 3.0,
)

/**
 * An on-device, full-text-search style intent resolver:
 *
 * 1. **Analyze**: normalize, merge phrases ("near me", "door dash"), fix typos against the known vocabulary,
 *    map synonyms ("show" -> "open", "places" -> "business") and stem.
 * 2. **Rank**: score every function with [Bm25Index] over its example phrases (one document per example,
 *    weighted by how much of the example the sentence covers; a function scores as its best example).
 * 3. **Adjust**:
 *    - boost functions of the feature the sentence names and penalize the others;
 *    - with no feature named, boost the current screen's functions;
 *    - reward functions whose required parameters were all found, and penalize words a function can't explain.
 * 4. **Decide**: execute the clear winner, ask "did you mean" for a close race, ask for a missing parameter, or
 *    give up below [ResolverConfig.minScore].
 */
@Singleton
class FtsIntentResolver @Inject constructor(
    private val catalog: AssistantCatalog,
    private val config: ResolverConfig,
) : AssistantIntentResolver {

    private val analyzer = TextAnalyzer(vocabulary = catalogVocabulary())
    private val slots = SlotExtractor(analyzer)
    private val index: Bm25Index<String> = Bm25Index(catalog.functions.flatMap { spec -> documents(spec) })

    private val destinationTerms: Map<AppDestination, String> = mapOf(
        AppDestination.BUSINESS to SynonymLexicon.BUSINESS,
        AppDestination.DOORDASH to SynonymLexicon.RESTAURANT,
        AppDestination.COUNTRIES to SynonymLexicon.COUNTRY,
        AppDestination.VIDEO to SynonymLexicon.VIDEO,
        AppDestination.SETTINGS to SynonymLexicon.SETTINGS,
    )

    internal data class Scored(val spec: AssistantFunctionSpec, val score: Double, val args: Map<String, String>)

    override fun resolve(text: String, context: AppDestination?): Resolution {
        val ranked = rank(text, context)
        val best = ranked.firstOrNull() ?: return Resolution.Unrecognized
        if (best.score < config.minScore) return Resolution.Unrecognized
        val runnerUp = ranked.getOrNull(1)
        if (runnerUp != null && best.score - runnerUp.score < config.clarifyMargin) {
            return Resolution.Clarify(ranked.filter { best.score - it.score < config.clarifyMargin }.take(3).map { it.spec })
        }
        return complete(best.spec, best.args)
    }

    override fun resolveFor(functionId: String, text: String): Resolution {
        val spec = catalog.find(functionId) ?: return Resolution.Unrecognized
        return complete(spec, slots.extract(spec, analyzer.analyze(text)))
    }

    override fun fill(pending: PendingParam, text: String): Resolution {
        val spec = catalog.find(pending.functionId) ?: return Resolution.Unrecognized
        val param = spec.param(pending.missing) ?: return Resolution.Unrecognized
        val value = when (val type = param.type) {
            is ParamType.Choice -> slots.normalizeChoice(type, text)
            else -> text.trim().trim('"', '“', '”', '.', '!', '?', ' ').ifBlank { null }
        } ?: return Resolution.AskParam(pending)
        return complete(spec, pending.args + (param.name to value))
    }

    override fun looksLikeRequest(text: String): Boolean =
        analyzer.analyze(text).tokens.any { it.canonical in SynonymLexicon.actionWords }

    internal fun rank(text: String, context: AppDestination?): List<Scored> {
        val analyzed = analyzer.analyze(text)
        val terms = analyzed.terms
        if (terms.isEmpty()) return emptyList()
        val named = destinationTerms.filterValues { it in terms }.keys
        return index.search(terms).map { (functionId, match) ->
            val spec = catalog.find(functionId)!!
            val args = slots.extract(spec, analyzed)
            val valueTerms = args.values.flatMapTo(HashSet()) { analyzer.analyze(it).terms }
            val explained = match.matchedTerms + valueTerms
            val queryTerms = terms.toSet()
            val unexplainedPenalty = queryTerms.filter { it !in explained }.sumOf { term ->
                if (index.contains(term)) config.unexplainedTermPenalty else config.unknownTermPenalty
            }
            val valueCredit = queryTerms.count { it in valueTerms && !index.contains(it) } * config.unknownTermInValueCredit
            val swallowedPenalty = slots.foreignCueCount(spec, args) * config.foreignCuePenalty
            val score = match.score + adjustment(spec, named, context, args) - unexplainedPenalty + valueCredit - swallowedPenalty
            Scored(spec, score, args)
        }.sortedByDescending { it.score }
    }

    private fun adjustment(
        spec: AssistantFunctionSpec,
        named: Set<AppDestination>,
        context: AppDestination?,
        args: Map<String, String>,
    ): Double {
        var delta = 0.0
        val required = spec.params.filter { it.required }
        val slotsFilled = required.all { it.name in args }
        val destination = spec.destination
        delta += when {
            destination == null ->
                // An app-wide function whose parameters captured the named feature ("open business") fits as
                // well as that feature's own functions.
                if (named.isNotEmpty() && required.isNotEmpty() && slotsFilled) config.destinationBoost else 0.0
            destination in named -> config.destinationBoost
            named.isNotEmpty() -> -config.otherDestinationPenalty
            destination == context -> config.contextBoost
            else -> 0.0
        }
        if (required.isNotEmpty()) {
            delta += if (slotsFilled) config.slotsFilledBonus else -config.missingSlotPenalty
        }
        if (slotsFilled) {
            delta += spec.params.count { !it.required && it.name in args } * config.optionalSlotBonus
        }
        return delta
    }

    private fun complete(spec: AssistantFunctionSpec, found: Map<String, String>): Resolution {
        val args = found.toMutableMap()
        spec.params.forEach { param -> if (param.name !in args) param.defaultValue?.let { args[param.name] = it } }
        val missing: ParamSpec? = spec.params.firstOrNull { it.required && args[it.name].isNullOrBlank() }
        if (missing != null) return Resolution.AskParam(PendingParam(spec.id, args, missing.name))
        return Resolution.Execute(AssistantCommand(functionId = spec.id, destination = spec.destination, args = args))
    }

    /** One document per example; a choice placeholder becomes one document per option word. */
    private fun documents(spec: AssistantFunctionSpec): List<Pair<String, List<String>>> {
        val choices = spec.params.mapNotNull { p -> (p.type as? ParamType.Choice)?.let { p.name to it } }.toMap()
        val keywordTerms = spec.keywords.flatMap { analyzer.analyze(it).terms }
        return spec.examples.flatMap { example -> expand(example, choices) }
            .map { phrase -> spec.id to (analyzer.analyze(phrase).terms + keywordTerms) }
    }

    private fun expand(example: String, choices: Map<String, ParamType.Choice>): List<String> {
        val placeholder = PLACEHOLDER.find(example) ?: return listOf(example)
        val choice = choices[placeholder.groupValues[1]]
        val fillers = choice?.options?.flatMap { (value, synonyms) -> synonyms + value }?.distinct() ?: listOf("")
        return fillers.flatMap { expand(example.replaceRange(placeholder.range, it), choices) }
    }

    private fun catalogVocabulary(): Set<String> = catalog.functions.flatMap { spec ->
        val choiceWords = spec.params.flatMap { p -> (p.type as? ParamType.Choice)?.options?.flatMap { it.value + it.key }.orEmpty() }
        spec.examples.map { it.replace(PLACEHOLDER, " ") } + spec.keywords + choiceWords
    }.flatMap { TextNormalizer.tokens(it) }.toSet()

    private companion object {
        val PLACEHOLDER = Regex("\\{(\\w+)\\}")
    }
}
