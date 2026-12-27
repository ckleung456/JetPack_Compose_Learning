package com.example.domain

/**
 * How names (rooms and people) are cleaned, the same rule as the chat server's `cleanName`
 * (server/chat-relay/src/protocol.ts): invisible characters removed, whitespace runs made one space, trimmed. So two
 * names that look the same are the same, and a room's id (its cleaned name, lowercased) comes out identical on both
 * sides. server/chat-relay/test/fixtures/names.json is checked against both implementations.
 *
 * Removed: control characters, text-direction overrides and marks (they can make a name display backwards),
 * zero-width space, word joiner and invisible operators, soft hyphen, BOM and other format characters with no
 * visible use in a name.
 *
 * Kept, because emoji and some scripts need them: the zero-width joiner U+200D (👨‍👩‍👧, 🏳️‍🌈), the non-joiner U+200C
 * (Persian, Indic scripts), variation selectors (❤️), skin tones and tag characters (flags such as 🏴󠁧󠁢󠁥󠁮󠁧󠁿).
 *
 * Lengths are counted in UTF-16 units on both sides ([String.length], JavaScript's `length`), so an emoji built from
 * several code points counts as several characters.
 */
object Names {
    private val INVISIBLE = Regex(
        "[\\u0000-\\u0008\\u000E-\\u001F\\u007F-\\u009F\\u00AD\\u061C\\u180E\\u200B\\u200E\\u200F" +
            "\\u202A-\\u202E\\u2060-\\u2064\\u2066-\\u206F\\uFEFF\\uFFF9-\\uFFFB]"
    )

    // Spelled out rather than \s, which means different things in Java and JavaScript regexes.
    private val WHITESPACE = Regex(
        "[\\u0009-\\u000D\\u0020\\u0085\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]+"
    )

    fun clean(name: String): String = name.replace(INVISIBLE, "").replace(WHITESPACE, " ").trim()
}
