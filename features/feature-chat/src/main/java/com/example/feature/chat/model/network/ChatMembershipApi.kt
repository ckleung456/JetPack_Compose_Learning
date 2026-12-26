package com.example.feature.chat.model.network

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.PUT
import retrofit2.http.Path

interface ChatMembershipApi {
    @PUT("v1/rooms/{roomId}/membership")
    suspend fun join(
        @Path("roomId") roomId: String,
        @Body body: JoinRoomBody
    ): Response<JoinRoomResponse>

    @DELETE("v1/rooms/{roomId}/membership")
    suspend fun leave(@Path("roomId") roomId: String): Response<Unit>
}

data class JoinRoomBody(val roomName: String)

data class JoinRoomResponse(val room: RoomDto)
