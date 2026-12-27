package com.example.feature.chat.model.domain

import com.example.domain.DataError
import com.example.domain.Kind

/** Why a chat operation failed. */
sealed interface ChatError : DataError {
    /** No connection to the chat server right now. */
    data object NotConnected : ChatError {
        override val kind = Kind.NETWORK
        override val message: String? = null
    }

    /** The server didn't answer in time. */
    data object Timeout : ChatError {
        override val kind = Kind.NETWORK
        override val message: String? = null
    }

    /** The server rejected the request. */
    data class Rejected(override val message: String?) : ChatError {
        override val kind = Kind.HTTP
    }

    /** This account made as many new rooms as the server allows in an hour; joining existing rooms still works. */
    data class TooManyNewRooms(val retryAfterMs: Long?) : ChatError {
        override val kind = Kind.HTTP
        override val message: String? = null
    }

    /** This account is in as many rooms as the server allows; leave one to join another. */
    data object TooManyRooms : ChatError {
        override val kind = Kind.HTTP
        override val message: String? = null
    }

    /** Creating a room whose name is already used; the caller can offer to join [room] instead. */
    data class NameTaken(val room: RoomSummary) : ChatError {
        override val kind = Kind.UNEXPECTED
        override val message: String? = null
    }

    /** The room name is empty or too long. */
    data object InvalidName : ChatError {
        override val kind = Kind.UNEXPECTED
        override val message: String? = null
    }

    /** The display name is empty or too long. */
    data object InvalidDisplayName : ChatError {
        override val kind = Kind.UNEXPECTED
        override val message: String? = null
    }

    /** The room's join hasn't reached the server yet ([RoomPending.JOIN]): retry it before sending. */
    data object NotJoined : ChatError {
        override val kind = Kind.UNEXPECTED
        override val message: String? = null
    }

    /** The room isn't on this device: deleted, or a stale notification for a room left earlier. */
    data object RoomNotFound : ChatError {
        override val kind = Kind.UNEXPECTED
        override val message: String? = null
    }
}
