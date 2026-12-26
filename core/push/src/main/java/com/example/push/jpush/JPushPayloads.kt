package com.example.push.jpush

import com.example.push.PushMessageHandler
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** Turns the JSON extras of a JPush message into the string map that [PushMessageHandler]s read. */
internal object JPushPayloads {

    /**
     * Top-level primitive values become strings (numbers included); nested objects and arrays are dropped.
     * Returns an empty map for missing or malformed extras.
     *
     * @param notificationShown whether JPush or the phone's push service already showed a notification for it.
     */
    fun toData(extras: String?, notificationShown: Boolean): Map<String, String> {
        if (extras.isNullOrBlank()) return emptyMap()
        val json = try {
            Json.parseToJsonElement(extras).jsonObject
        } catch (e: IllegalArgumentException) { // SerializationException extends it; also thrown for a non-object
            return emptyMap()
        }
        val data = json.primitives()
        if (data.isEmpty()) return emptyMap()
        return if (notificationShown) data + (PushMessageHandler.KEY_NOTIFICATION_SHOWN to "true") else data
    }

    private fun JsonObject.primitives(): Map<String, String> =
        entries.mapNotNull { (key, value) -> (value as? JsonPrimitive)?.let { key to it.content } }
            .toMap()
}
