package com.example.feature.chat.model.domain

/**
 * Room names are their own ids: "Hiking Club", " hiking   club " and "HIKING CLUB" are the same room. The id is the
 * name trimmed, with runs of whitespace collapsed, lowercased.
 */
object RoomNames {
    const val MAX_LENGTH = 40

    fun clean(name: String): String = name.trim().replace(WHITESPACE, " ")

    fun toRoomId(name: String): String = clean(name).lowercase()

    fun isValid(name: String): Boolean =
        clean(name).let { it.isNotEmpty() && it.length <= MAX_LENGTH }

    private val WHITESPACE = Regex("\\s+")
}
