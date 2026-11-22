package com.example.shared.lib.text

/**
 * A small English suffix stripper, so word forms match: "countries" and "country", "searching" and "search",
 * "liked" and "like", "businesses" and "business". It does not have to produce real words, only the same stem for
 * the forms of a word. Use it on [TextNormalizer] output.
 */
object LightStemmer {
    private const val MIN_STEM = 3
    private val vowels = setOf('a', 'e', 'i', 'o', 'u')

    fun stem(word: String): String {
        if (word.length <= MIN_STEM || word.any { it.isDigit() }) return word
        var w = word
        w = when {
            w.endsWith("ies") && w.length > 4 -> w.dropLast(3) + "y"
            w.endsWith("sses") -> w.dropLast(2)
            w.endsWith("ss") || w.endsWith("us") || w.endsWith("is") -> w
            w.endsWith("ches") || w.endsWith("shes") || w.endsWith("xes") || w.endsWith("zes") -> w.dropLast(2)
            w.endsWith("s") -> w.dropLast(1)
            else -> w
        }
        w = when {
            w.endsWith("ing") && w.length - 3 >= MIN_STEM && w.dropLast(3).any { it in vowels } -> undouble(w.dropLast(3))
            w.endsWith("ed") && w.length - 2 >= MIN_STEM && w.dropLast(2).any { it in vowels } -> undouble(w.dropLast(2))
            else -> w
        }
        // "like"/"liked"/"liking" -> "lik": dropping a final "e" makes the forms meet.
        if (w.endsWith("e") && w.length > MIN_STEM) w = w.dropLast(1)
        return w
    }

    /** "running" -> "runn" -> "run". Keeps "ll", "ss" and "zz", which belong to the word ("spell", "pass"). */
    private fun undouble(stem: String): String {
        if (stem.length < 2) return stem
        val last = stem.last()
        return if (last == stem[stem.length - 2] && last !in vowels && last !in "lsz") stem.dropLast(1) else stem
    }
}
