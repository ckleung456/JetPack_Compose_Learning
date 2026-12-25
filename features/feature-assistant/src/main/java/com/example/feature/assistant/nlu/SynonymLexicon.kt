package com.example.feature.assistant.nlu

/**
 * The words people use for the same thing. Every word in a group becomes the group's canonical word before
 * stemming and ranking, so "show restaurants", "take me to doordash" and "go to food delivery" all mean
 * `open restaurant`. Canonical words are also the "intent words" that are not part of a parameter value.
 */
internal object SynonymLexicon {
    const val OPEN = "open"
    const val SEARCH = "search"
    const val FILTER = "filter"
    const val LIKE = "like"
    const val UNLIKE = "unlike"
    const val REFRESH = "refresh"
    const val BACK = "back"
    const val CLEAR = "clear"
    const val HELP = "help"
    const val DETAIL = "detail"
    const val ADDRESS = "address"
    const val CURRENT_LOCATION = "currentlocation"
    const val BUSINESS = "business"
    const val RESTAURANT = "restaurant"
    const val COUNTRY = "country"
    const val VIDEO = "video"
    const val SETTINGS = "settings"

    private val groups: Map<String, Set<String>> = mapOf(
        OPEN to setOf("open", "show", "go", "goto", "navigate", "take", "launch", "switch", "display", "view", "visit", "bring", "see", "jump", "play", "watch"),
        SEARCH to setOf("search", "find", "look", "lookup", "seek", "locate", "hunt", "query"),
        FILTER to setOf("filter", "only", "narrow", "restrict"),
        LIKE to setOf("like", "likes", "favorite", "favourite", "favorites", "favourites", "fav", "love", "heart", "star", "save", "bookmark"),
        UNLIKE to setOf("unlike", "unfavorite", "unfavourite", "unheart", "unstar", "unsave", "unbookmark", "remove", "dislike", "delete"),
        REFRESH to setOf("refresh", "reload", "update", "retry", "rerun"),
        BACK to setOf("back", "return", "previous"),
        CLEAR to setOf("clear", "reset", "cancel", "dismiss"),
        HELP to setOf("help", "commands", "command", "assist", "capabilities"),
        DETAIL to setOf("detail", "details", "info", "information", "tell"),
        ADDRESS to setOf("address", "location", "area"),
        BUSINESS to setOf("business", "businesses", "place", "places", "shop", "shops", "spot", "spots", "yelp", "venue", "venues", "store", "stores"),
        RESTAURANT to setOf("restaurant", "restaurants", "doordash", "eatery", "eateries", "food", "delivery", "diner"),
        COUNTRY to setOf("country", "countries", "nation", "nations"),
        VIDEO to setOf("video", "videos", "clip", "clips", "reel", "reels", "shorts", "feed", "tiktok", "movie", "movies"),
        SETTINGS to setOf("settings", "setting", "preferences", "preference", "options", "config", "configuration"),
    )

    private val canonicalBySurface: Map<String, String> =
        groups.flatMap { (canonical, words) -> words.map { it to canonical } }.toMap()

    /** Verbs that start a new request (used to tell an answer to a follow-up question from a new command). */
    val actionWords: Set<String> = setOf(OPEN, SEARCH, FILTER, LIKE, UNLIKE, REFRESH, BACK, CLEAR, HELP)

    val canonicalWords: Set<String> = groups.keys + CURRENT_LOCATION

    /** Every word the lexicon knows, for spelling correction. */
    val vocabulary: Set<String> = canonicalBySurface.keys + canonicalWords

    fun canonical(word: String): String = canonicalBySurface[word] ?: word

    /**
     * Multi-word phrases, matched on normalized tokens (longest first). A `null` replacement drops the phrase,
     * which removes filler like "i would like to" so "like" isn't read as liking something.
     */
    val phrases: List<Pair<List<String>, String?>> = listOf(
        "i would like to" to null, "i d like to" to null, "id like to" to null, "would like to" to null,
        "i want to" to null, "i need to" to null, "i wanna" to null, "i want" to null, "i need" to null,
        "can you" to null, "could you" to null, "would you" to null, "will you" to null,
        "what can you do" to HELP, "what do you do" to HELP, "how does this work" to HELP, "what can i say" to HELP,
        "door dash" to "doordash", "look up" to "lookup", "auto play" to "autoplay", "auto playing" to "autoplay",
        "go back" to BACK, "previous screen" to BACK, "previous page" to BACK,
        "my current location" to CURRENT_LOCATION, "current location" to CURRENT_LOCATION,
        "my location" to CURRENT_LOCATION, "near me" to CURRENT_LOCATION, "around me" to CURRENT_LOCATION,
        "where i am" to CURRENT_LOCATION, "gps" to CURRENT_LOCATION,
    ).map { (phrase, replacement) -> phrase.split(' ') to replacement }
        .sortedByDescending { it.first.size }

    /** Small words that carry no meaning for ranking. "all" and "only" are not here: they choose a filter. */
    val stopwords: Set<String> = setOf(
        "a", "an", "the", "me", "my", "mine", "please", "pls", "could", "would", "will", "you", "your", "i", "im",
        "to", "for", "with", "of", "on", "in", "at", "by", "from", "and", "or", "some", "any", "this", "that", "these",
        "those", "it", "its", "is", "are", "be", "do", "does", "page", "screen", "tab", "list", "section", "now",
        "thanks", "thank", "hey", "hi", "hello", "ok", "okay", "just", "want", "need", "let", "lets", "us", "our",
        "there", "here", "which", "what", "into", "up", "about", "again", "app", "one", "ones", "something",
    )

    /**
     * Words that introduce a value, most specific first. "look for business starting with ab" takes "ab" from
     * "starting with", not "business starting with ab" from "for".
     */
    val textCues: List<List<String>> = listOf(
        "starting with", "starts with", "start with", "beginning with", "begins with", "begin with",
        "with the name", "with name", "named", "called", "titled", "matching", "containing", "contains",
        "for", "about", "of", "with",
    ).map { it.split(' ') }

    val addressCues: List<List<String>> = listOf(
        "address to", "location to", "address", "location", "to", "at", "near", "around", "in",
    ).map { it.split(' ') }

    /** Words that are part of a cue phrase, so they are never a value on their own. */
    val cueWords: Set<String> = (textCues + addressCues).flatten().toSet()
}
