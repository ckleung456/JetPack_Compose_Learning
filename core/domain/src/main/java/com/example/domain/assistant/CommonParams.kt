package com.example.domain.assistant

/** Parameter types several features share. */
object CommonParams {
    const val LIKED_TRUE = "true"
    const val LIKED_FALSE = "false"

    /**
     * Like or unlike. "Unlike" words come first so "remove X from favorites" is read as unliking, even though
     * "favorites" is a "like" word.
     */
    val liked = ParamType.Choice(
        linkedMapOf(
            LIKED_FALSE to setOf(
                "unlike",
                "unfavorite",
                "unfavourite",
                "remove",
                "dislike",
                "unheart",
                "unsave",
                "false",
                "no"
            ),
            LIKED_TRUE to setOf(
                "like",
                "favorite",
                "favourite",
                "love",
                "heart",
                "save",
                "star",
                "true",
                "yes"
            ),
        )
    )
}
