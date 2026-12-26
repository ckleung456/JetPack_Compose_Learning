package com.example.feature.chat.ui.room

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.example.feature.chat.FakeChatNotifier
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.MainDispatcherRule
import com.example.feature.chat.message
import com.example.domain.Result
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.MessageStatus
import com.example.feature.chat.model.domain.toUiText
import com.example.feature.chat.model.domain.chatroom.ChatRoomAction
import com.example.feature.chat.model.domain.chatroom.ChatRoomEvent
import com.example.feature.chat.room
import com.example.feature.chat.usecase.FocusRoomUseCase
import com.example.feature.chat.usecase.LoadOlderMessagesUseCase
import com.example.feature.chat.usecase.MarkRoomReadUseCase
import com.example.feature.chat.usecase.ObserveConnectionUseCase
import com.example.feature.chat.usecase.ObserveMessagesUseCase
import com.example.feature.chat.usecase.ObserveRoomUseCase
import com.example.feature.chat.usecase.ResendMessageUseCase
import com.example.feature.chat.usecase.SendMessageUseCase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import com.example.feature.chat.testClock

class ChatRoomViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeChatRepository().apply { rooms.value = listOf(room("hiking")) }
    private val notifier = FakeChatNotifier()

    private fun TestScope.viewModel(savedStateHandle: SavedStateHandle = SavedStateHandle()) = ChatRoomViewModel(
        roomId = "hiking",
        savedStateHandle = savedStateHandle,
        observeRoomUseCase = ObserveRoomUseCase(repository),
        observeMessagesUseCase = ObserveMessagesUseCase(repository, testClock),
        connectionUseCase = ObserveConnectionUseCase(repository),
        sendMessageUseCase = SendMessageUseCase(repository),
        resendMessageUseCase = ResendMessageUseCase(repository),
        markRoomReadUseCase = MarkRoomReadUseCase(repository, notifier),
        focusRoomUseCase = FocusRoomUseCase(repository),
        loadOlderMessagesUseCase = LoadOlderMessagesUseCase(repository),
    ).also { vm -> backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} } }

    @Test
    fun `shows the room name and messages, newest first, with sender names on others' messages`() = runTest {
        repository.messages.value = mapOf(
            "hiking" to listOf(message("m2", "hiking", mine = true), message("m1", "hiking"))
        )
        val vm = viewModel()

        val state = vm.state.value
        assertEquals("Hiking", state.roomName)
        assertEquals(listOf("m2", "m1"), state.messages.map { it.id })
        assertEquals(listOf(false, true), state.messages.map { it.showSender })
    }

    @Test
    fun `sending clears the input and hands the text to the repository`() = runTest {
        val vm = viewModel()
        vm.onAction(ChatRoomAction.OnInputChange("hello"))
        vm.onAction(ChatRoomAction.OnSend)

        assertEquals(listOf("hiking" to "hello"), repository.sentTexts)
        assertEquals("", vm.state.value.input)
    }

    @Test
    fun `blank input is not sent`() = runTest {
        val vm = viewModel()
        vm.onAction(ChatRoomAction.OnInputChange("   "))
        vm.onAction(ChatRoomAction.OnSend)

        assertTrue(repository.sentTexts.isEmpty())
    }

    @Test
    fun `resend asks the repository to resend that message`() = runTest {
        repository.messages.value = mapOf("hiking" to listOf(message("m1", "hiking", mine = true, status = MessageStatus.FAILED)))
        val vm = viewModel()
        vm.onAction(ChatRoomAction.OnResend("m1"))

        assertEquals(listOf("m1"), repository.resent)
    }

    @Test
    fun `a resend that can't go out says why`() = runTest {
        repository.resendResult = Result.Error(ChatError.NotConnected)
        val vm = viewModel()

        vm.events.test {
            vm.onAction(ChatRoomAction.OnResend("m1"))
            assertEquals(ChatRoomEvent.ShowMessage(ChatError.NotConnected.toUiText()), awaitItem())
        }
    }

    @Test
    fun `marks read only while visible, including messages that arrive then`() = runTest {
        val vm = viewModel()
        repository.messages.value = mapOf("hiking" to listOf(message("m1", "hiking")))
        assertTrue(repository.markedRead.isEmpty())

        vm.onAction(ChatRoomAction.OnVisibilityChange(true))
        assertEquals(1, repository.markedRead.size)
        assertEquals(listOf("hiking"), notifier.cancelled)

        repository.messages.value = mapOf("hiking" to listOf(message("m2", "hiking"), message("m1", "hiking")))
        assertEquals(2, repository.markedRead.size)

        vm.onAction(ChatRoomAction.OnVisibilityChange(false))
        repository.messages.value = mapOf("hiking" to listOf(message("m3", "hiking")))
        assertEquals(2, repository.markedRead.size)
    }

    @Test
    fun `tells the repository when the room is on screen and when it isn't`() = runTest {
        val vm = viewModel()
        vm.onAction(ChatRoomAction.OnVisibilityChange(true))
        vm.onAction(ChatRoomAction.OnVisibilityChange(false))

        assertEquals(listOf("hiking" to true, "hiking" to false), repository.focus)
    }

    /** [count] messages of the room, newest (m{count-1}) first. */
    private fun cached(count: Int) {
        repository.messages.value = mapOf("hiking" to (count - 1 downTo 0).map { message("m$it", "hiking") })
    }

    @Test
    fun `opens on the newest page and shows more from the device before asking the server`() = runTest {
        cached(120)
        val vm = viewModel()
        assertEquals(50, vm.state.value.messages.size)

        vm.onAction(ChatRoomAction.OnReachedOldest)
        assertEquals(100, vm.state.value.messages.size)
        vm.onAction(ChatRoomAction.OnReachedOldest)
        assertEquals("m0", vm.state.value.messages.last().id)
        assertTrue(repository.loadedOlder.isEmpty())

        // Everything on the device is shown: the next page comes from the server.
        vm.onAction(ChatRoomAction.OnReachedOldest)
        assertEquals(listOf("hiking"), repository.loadedOlder)
    }

    @Test
    fun `a window that already held everything on the device goes on to the server`() = runTest {
        cached(50)
        val vm = viewModel()
        vm.onAction(ChatRoomAction.OnReachedOldest)

        assertEquals(50, vm.state.value.messages.size)
        assertEquals(listOf("hiking"), repository.loadedOlder)
    }

    @Test
    fun `shows loading while a page is fetched, and asks only once meanwhile`() = runTest {
        cached(10)
        val gate = CompletableDeferred<Unit>().also { repository.loadOlderGate = it }
        val vm = viewModel()
        vm.onAction(ChatRoomAction.OnReachedOldest)
        assertTrue(vm.state.value.loadingOlder)
        vm.onAction(ChatRoomAction.OnReachedOldest)
        assertEquals(1, repository.loadedOlder.size)

        gate.complete(Unit)
        assertFalse(vm.state.value.loadingOlder)
    }

    @Test
    fun `new messages don't push the oldest shown ones out of a full window`() = runTest {
        cached(50)
        val vm = viewModel()
        val older = repository.messages.value.getValue("hiking")
        repository.messages.value = mapOf("hiking" to listOf(message("n2", "hiking"), message("n1", "hiking")) + older)

        assertEquals(52, vm.state.value.messages.size)
        assertEquals("n2", vm.state.value.messages.first().id)
        assertEquals("m0", vm.state.value.messages.last().id)
    }

    @Test
    fun `leaves when the room no longer exists`() = runTest {
        repository.rooms.value = emptyList()
        val vm = viewModel()
        vm.events.test {
            assertTrue(awaitItem() is ChatRoomEvent.ShowMessage)
            assertEquals(ChatRoomEvent.NavigateBack, awaitItem())
        }
    }

    @Test
    fun `restores the unsent input after process death`() = runTest {
        val vm = viewModel(SavedStateHandle(mapOf("chatRoom.input" to "half typed")))
        assertEquals("half typed", vm.state.value.input)
    }
}
