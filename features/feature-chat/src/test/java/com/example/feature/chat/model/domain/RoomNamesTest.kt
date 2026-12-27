package com.example.feature.chat.model.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The app and the server must clean names and derive room ids identically: the server refuses a room whose id doesn't
 * match its own toRoomId. Both run server/chat-relay/test/fixtures/names.json, so neither can change the rule alone.
 */
class RoomNamesTest {

    @Serializable
    private data class Case(val name: String, val input: String, val clean: String, val roomId: String)

    private val cases: List<Case> by lazy {
        // The unit test's working directory is the module; walk up to the repository root.
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "server/chat-relay").isDirectory }
        Json.decodeFromString(File(root, "server/chat-relay/test/fixtures/names.json").readText())
    }

    @Test
    fun `cleans names and derives room ids exactly like the server`() {
        assertTrue(cases.size > 10)
        for (case in cases) {
            assertEquals(case.name, case.clean, RoomNames.clean(case.input))
            assertEquals(case.name, case.roomId, RoomNames.toRoomId(case.input))
        }
    }

    @Test
    fun `a name of only invisible characters is not valid`() {
        assertFalse(RoomNames.isValid("\u200b\u202e"))
        assertTrue(RoomNames.isValid("🍕"))
    }
}
