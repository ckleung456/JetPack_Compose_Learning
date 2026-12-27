package com.example.feature.chat.api

/** Which chat rooms this device has, for callers outside the chat feature (e.g. a notification deep link). */
interface JoinedChatRooms {
    /** Whether [roomId] is one of the user's rooms on this device (joined, or joining). */
    suspend fun isJoined(roomId: String): Boolean
}
