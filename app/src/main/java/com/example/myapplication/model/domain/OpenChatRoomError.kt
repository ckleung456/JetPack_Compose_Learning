package com.example.myapplication.model.domain

import com.example.domain.Error

sealed interface OpenChatRoomError : Error {
    /** Not one of the user's rooms on this device (unknown, malformed or left since): the link just opens the app. */
    data object NotTheUsersRoom : OpenChatRoomError
}
