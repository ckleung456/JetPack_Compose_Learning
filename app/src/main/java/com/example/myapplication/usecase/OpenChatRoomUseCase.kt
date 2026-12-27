package com.example.myapplication.usecase

import com.example.domain.ErrorExcept
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.api.ChatRoute
import com.example.feature.chat.api.JoinedChatRooms
import com.example.myapplication.model.domain.OpenChatRoomError
import com.example.myapplication.model.domain.OpenRoomInput
import com.example.myapplication.model.domain.OpenRoomResult
import com.example.myapplication.model.domain.ShellNavigationStep
import com.example.shared.lib.FlowUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * A chat notification was tapped: open that room, with the room list beneath it so Back leads there.
 *
 * Only the user's own rooms on this device are opened. The activity that receives notification taps has to stay
 * exported (JPush starts it by its action), so any app on the device can send it a room id. Anything else (an unknown
 * or malformed id, a room left since) fails with [OpenChatRoomError.NotTheUsersRoom], and so does a failed check: the
 * link then just opens the app.
 *
 * - Already showing that room: no steps.
 * - Showing another room: replace it, so rooms don't pile up.
 * - Showing the room list: open the room on top.
 * - Anywhere else: open the room list, then the room.
 */
class OpenChatRoomUseCase @Inject constructor(
    private val rooms: JoinedChatRooms
) : FlowUseCase<OpenRoomInput, OpenRoomResult, OpenRoomResult>() {
    companion object {
        /** The server's longest room id (LIMITS.roomNameLength). */
        private const val MAX_ROOM_ID_LENGTH = 40
    }

    override suspend fun flowWork(input: OpenRoomInput): Flow<OpenRoomResult> = flow {
        val (roomId, currentRoute) = input
        if (roomId.isNullOrBlank() || roomId.length > MAX_ROOM_ID_LENGTH || !rooms.isJoined(roomId)) {
            throw ErrorExcept(OpenChatRoomError.NotTheUsersRoom)
        }
        val target = ChatRoute.Room(roomId)
        val steps = when (currentRoute) {
            target -> emptyList()
            is ChatRoute.Room -> listOf(ShellNavigationStep.Back, ShellNavigationStep.Navigate(target))
            ChatRoute.Rooms -> listOf(ShellNavigationStep.Navigate(target))
            else -> listOf(ShellNavigationStep.Navigate(ChatRoute.Rooms), ShellNavigationStep.Navigate(target))
        }
        emit(OpenRoomResult(target, steps))
    }

    override suspend fun onSucceedDataHandling(intermediate: OpenRoomResult): UseCaseOutputWithStatus.Success<OpenRoomResult> =
        UseCaseOutputWithStatus.Success(result = intermediate)
}
