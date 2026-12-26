package com.example.feature.chat.module.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.feature.chat.ChatTestDatabase
import com.example.feature.chat.FakeChatNotifier
import com.example.feature.chat.FakeChatSocket
import com.example.feature.chat.FakePendingRoomsScheduler
import com.example.feature.chat.model.domain.ConnectionState
import com.example.feature.chat.model.domain.RoomPending
import com.example.feature.chat.model.local.ChatRoomEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatSignOutHookTest {

    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ChatTestDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val socket = FakeChatSocket().apply { state.value = ConnectionState.CONNECTED }
    private val scheduler = FakePendingRoomsScheduler()

    @After
    fun tearDown() = db.close()

    @Test
    fun `signing out cancels the background retry, disconnects and clears chat`() = runTest {
        db.chatDao().insertRoom(ChatRoomEntity(roomId = "hiking", roomName = "Hiking", joinedAt = 0, pending = RoomPending.LEAVE))

        ChatSignOutHook(db.chatDao(), socket, FakeChatNotifier(), scheduler).onSignedOut()

        assertEquals(1, scheduler.cancelled)
        assertEquals(ConnectionState.DISCONNECTED, socket.state.value)
        assertTrue(db.chatDao().getRooms().isEmpty())
    }
}
