package com.example.feature.chat.module.network

import com.example.feature.chat.decodeClientFrame
import com.example.feature.chat.model.network.ClientFrame
import com.example.feature.chat.model.network.ServerFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatProtocolTest {
    private val protocol = ChatProtocol()

    @Test
    fun `encodes client frames with their type`() {
        val json = protocol.encode(ClientFrame.Send("m1", "hiking", "Hiking", "Sam", "hi", 5))
        assertTrue(json, json.contains("\"type\":\"send\""))
        assertEquals(ClientFrame.Send("m1", "hiking", "Hiking", "Sam", "hi", 5), decodeClientFrame(json))
    }

    @Test
    fun `decodes server frames and ignores unknown fields`() {
        val frame = protocol.decode(
            """{"type":"msg","id":"m1","roomId":"hiking","roomName":"Hiking","senderId":"u2","senderName":"Alex","text":"hi","sentAt":7,"extra":true}"""
        )
        assertEquals(ServerFrame.Msg("m1", "hiking", "Hiking", "u2", "Alex", "hi", 7), frame)
        assertEquals(ServerFrame.Ack("m1", 9), protocol.decode("""{"type":"ack","id":"m1","sentAt":9}"""))
    }

    @Test
    fun `unknown frame types and malformed text decode to null`() {
        assertNull(protocol.decode("""{"type":"typing","roomId":"hiking"}"""))
        assertNull(protocol.decode("not json"))
        assertNull(protocol.decode("""{"type":"ack"}"""))
    }
}
