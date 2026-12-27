package com.example.myapplication.usecase

import com.example.feature.chat.api.JoinedChatRooms
import javax.inject.Inject

/**
 * Whether a chat deep link may open room [roomId]. The activity that receives chat notification taps has to stay
 * exported (JPush starts it by its action), so any app on the device can send it a room id. Only rooms the user has
 * on this device are opened; anything else (an unknown or malformed id, a room left since) just opens the app.
 */
class CanOpenChatRoomUseCase @Inject constructor(private val rooms: JoinedChatRooms) {
    suspend operator fun invoke(roomId: String?): Boolean =
        !roomId.isNullOrBlank() && roomId.length <= MAX_ROOM_ID_LENGTH && rooms.isJoined(roomId)

    private companion object {
        /** The server's longest room id (LIMITS.roomNameLength). */
        const val MAX_ROOM_ID_LENGTH = 40
    }
}
