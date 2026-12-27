package com.example.myapplication.usecase

import com.example.domain.UnexpectedError
import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.feature.chat.api.ChatRoute
import com.example.feature.chat.api.JoinedChatRooms
import com.example.feature.country.api.CountryRoute
import com.example.myapplication.model.domain.OpenChatRoomError
import com.example.myapplication.model.domain.OpenRoomInput
import com.example.myapplication.model.domain.OpenRoomResult
import com.example.myapplication.model.domain.ShellNavigationStep.Navigate
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenChatRoomUseCaseTest {

    private val joined = object : JoinedChatRooms {
        override suspend fun isJoined(roomId: String) = roomId == "hiking club"
    }

    private suspend fun open(
        roomId: String?,
        route: androidx.navigation3.runtime.NavKey? = null,
        rooms: JoinedChatRooms = joined
    ) =
        OpenChatRoomUseCase(rooms)(OpenRoomInput(roomId, route)).toList()

    @Test
    fun `progress, then the room and its steps`() = runTest {
        val outputs = open("hiking club", CountryRoute.Countries)

        assertTrue(outputs.first() is Progress)
        assertEquals(
            OpenRoomResult(
                ChatRoute.Room("hiking club"),
                listOf(Navigate(ChatRoute.Rooms), Navigate(ChatRoute.Room("hiking club")))
            ),
            (outputs.last() as Success).result
        )
    }

    @Test
    fun `the room already showing gives no steps`() = runTest {
        val result = (open("hiking club", ChatRoute.Room("hiking club")).last() as Success).result

        assertEquals(emptyList<Any>(), result.steps)
    }

    @Test
    fun `a room that isn't the user's, a blank or an over-long id fail as not the user's room`() =
        runTest {
            listOf("someone else's room", " ", null, "x".repeat(41)).forEach { roomId ->
                assertEquals(
                    OpenChatRoomError.NotTheUsersRoom,
                    (open(roomId).last() as Failed).error
                )
            }
        }

    @Test
    fun `a check that fails opens nothing`() = runTest {
        val broken = object : JoinedChatRooms {
            override suspend fun isJoined(roomId: String): Boolean = error("database closed")
        }

        assertTrue((open("hiking club", rooms = broken).last() as Failed).error is UnexpectedError)
    }
}
