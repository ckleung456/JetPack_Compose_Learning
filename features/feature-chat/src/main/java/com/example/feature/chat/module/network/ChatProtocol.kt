package com.example.feature.chat.module.network

import com.example.feature.chat.model.network.ClientFrame
import com.example.feature.chat.model.network.ServerFrame
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import javax.inject.Inject

/** Encodes and decodes [ClientFrame]s and [ServerFrame]s. */
class ChatProtocol @Inject constructor() {

    private val json = Json {
        classDiscriminator = "type"
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(frame: ClientFrame): String = json.encodeToString(ClientFrame.serializer(), frame)

    /** Returns null for frames this version doesn't understand, so newer servers don't break older apps. */
    fun decode(text: String): ServerFrame? = try {
        json.decodeFromString(ServerFrame.serializer(), text)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
