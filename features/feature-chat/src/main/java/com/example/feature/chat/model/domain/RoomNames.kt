package com.example.feature.chat.model.domain

import com.example.domain.Names

/**
 * Room names are their own ids: "Hiking Club", " hiking   club " and "HIKING CLUB" are the same room. The id is the
 * name cleaned ([Names.clean]: invisible characters out, whitespace collapsed, trimmed), lowercased: the same rule as
 * the server's toRoomId, which refuses a room whose id doesn't match.
 */
object RoomNames {
    const val MAX_LENGTH = 40

    fun clean(name: String): String = Names.clean(name)

    fun toRoomId(name: String): String = clean(name).lowercase()

    fun isValid(name: String): Boolean =
        clean(name).let { it.isNotEmpty() && it.length <= MAX_LENGTH }
}
