package com.example.feature.chat.module.local

import com.example.feature.chat.api.JoinedChatRooms
import javax.inject.Inject

/** [JoinedChatRooms] from the chat database: a room is the user's when it is stored on this device. */
class RoomJoinedChatRooms @Inject constructor(private val dao: ChatDao) : JoinedChatRooms {
    override suspend fun isJoined(roomId: String): Boolean = dao.getRoom(roomId) != null
}
