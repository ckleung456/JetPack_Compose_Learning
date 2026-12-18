package com.example.feature.chat.ui.rooms

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.example.domain.Result
import com.example.feature.chat.FakeChatNotifier
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.FakePreferencesDataStore
import com.example.feature.chat.MainDispatcherRule
import com.example.feature.chat.R
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.model.domain.chats.ChatRoomsAction
import com.example.feature.chat.model.domain.chats.ChatRoomsDialog
import com.example.feature.chat.model.domain.chats.ChatRoomsEvent
import com.example.feature.chat.module.local.ChatProfileRepository
import com.example.feature.chat.room
import com.example.feature.chat.testClock
import com.example.feature.chat.usecase.CreateRoomUseCase
import com.example.feature.chat.usecase.DeleteRoomUseCase
import com.example.feature.chat.usecase.JoinRoomUseCase
import com.example.feature.chat.usecase.ObserveConnectionUseCase
import com.example.feature.chat.usecase.ObserveProfileUseCase
import com.example.feature.chat.usecase.ObserveRoomsUseCase
import com.example.feature.chat.usecase.SearchRoomsUseCase
import com.example.feature.chat.usecase.SetDisplayNameUseCase
import com.example.presentation.model.UiText
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChatRoomsViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeChatRepository()
    private val notifier = FakeChatNotifier()
    private val profiles = ChatProfileRepository(FakePreferencesDataStore())

    private suspend fun TestScope.viewModel(
        named: Boolean = true,
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
    ): ChatRoomsViewModel {
        if (named) profiles.setDisplayName("Sam")
        return ChatRoomsViewModel(
            savedStateHandle = savedStateHandle,
            observeRooms = ObserveRoomsUseCase(repository, testClock),
            observeProfile = ObserveProfileUseCase(profiles),
            observeConnection = ObserveConnectionUseCase(repository),
            createRoom = CreateRoomUseCase(repository),
            joinRoom = JoinRoomUseCase(repository),
            searchRooms = SearchRoomsUseCase(repository),
            deleteRoom = DeleteRoomUseCase(repository, notifier),
            setDisplayName = SetDisplayNameUseCase(profiles),
        ).also { vm -> backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} } }
    }

    @Test
    fun `shows rooms in the repository's order with unread counts`() = runTest {
        repository.rooms.value = listOf(room("hiking", unread = 2), room("books"))
        val vm = viewModel()

        assertEquals(listOf("hiking", "books"), vm.state.value.rooms.map { it.roomId })
        assertEquals(2, vm.state.value.rooms.first().unreadCount)
    }

    @Test
    fun `asks for a name first, and leaves the chat if the user declines`() = runTest {
        val vm = viewModel(named = false)
        assertEquals(ChatRoomsDialog.EditName(input = "", isRequired = true), vm.state.value.dialog)

        vm.events.test {
            vm.onAction(ChatRoomsAction.OnDialogDismiss)
            assertEquals(ChatRoomsEvent.NavigateBack, awaitItem())
        }
    }

    @Test
    fun `saving a name closes the dialog`() = runTest {
        val vm = viewModel(named = false)
        vm.onAction(ChatRoomsAction.OnDialogInputChange("Robin"))
        vm.onAction(ChatRoomsAction.OnDialogConfirm)

        assertNull(vm.state.value.dialog)
        assertEquals("Robin", vm.state.value.displayName)
    }

    @Test
    fun `an invalid name keeps the dialog open and says why`() = runTest {
        val vm = viewModel(named = false)
        vm.events.test {
            vm.onAction(ChatRoomsAction.OnDialogInputChange("   "))
            vm.onAction(ChatRoomsAction.OnDialogConfirm)

            assertEquals(
                ChatRoomsEvent.ShowMessage(UiText.StringResource(R.string.chat_error_invalid_name)),
                awaitItem(),
            )
        }
        assertTrue(vm.state.value.dialog is ChatRoomsDialog.EditName)
        assertNull(vm.state.value.displayName)
    }

    @Test
    fun `joining a search result joins it, closes the search and opens the room`() = runTest {
        repository.searchResult = { Result.Success(listOf(RoomSummary("books", "Books"))) }
        val vm = viewModel()
        vm.onAction(ChatRoomsAction.OnSearchActiveChange(true))
        vm.onAction(ChatRoomsAction.OnSearchQueryChange("boo"))
        advanceTimeBy(301)
        val result = vm.state.value.search.results.single()
        assertFalse(result.isJoined)

        vm.events.test {
            vm.onAction(ChatRoomsAction.OnSearchResultClick(result))
            assertEquals(ChatRoomsEvent.NavigateToRoom("books"), awaitItem())
        }
        assertEquals(listOf(RoomSummary("books", "Books")), repository.joined)
        assertFalse(vm.state.value.search.isActive)
    }

    @Test
    fun `creating a room opens it`() = runTest {
        val vm = viewModel()
        vm.events.test {
            vm.onAction(ChatRoomsAction.OnCreateClick)
            vm.onAction(ChatRoomsAction.OnDialogInputChange("Hiking"))
            vm.onAction(ChatRoomsAction.OnDialogConfirm)

            assertEquals(ChatRoomsEvent.NavigateToRoom("hiking"), awaitItem())
        }
        assertNull(vm.state.value.dialog)
    }

    @Test
    fun `a taken room name offers to join that room`() = runTest {
        val existing = RoomSummary("hiking", "Hiking")
        repository.createResult = { Result.Error(ChatError.NameTaken(existing)) }
        val vm = viewModel()

        vm.onAction(ChatRoomsAction.OnCreateClick)
        vm.onAction(ChatRoomsAction.OnDialogInputChange("hiking"))
        vm.onAction(ChatRoomsAction.OnDialogConfirm)
        assertEquals(ChatRoomsDialog.RoomExists(existing), vm.state.value.dialog)

        vm.events.test {
            vm.onAction(ChatRoomsAction.OnDialogConfirm)
            assertEquals(ChatRoomsEvent.NavigateToRoom("hiking"), awaitItem())
        }
        assertEquals(listOf(existing), repository.joined)
    }

    @Test
    fun `create errors stay in the dialog`() = runTest {
        repository.createResult = { Result.Error(ChatError.NotConnected) }
        val vm = viewModel()
        vm.onAction(ChatRoomsAction.OnCreateClick)
        vm.onAction(ChatRoomsAction.OnDialogInputChange("Hiking"))
        vm.onAction(ChatRoomsAction.OnDialogConfirm)

        val dialog = vm.state.value.dialog as ChatRoomsDialog.CreateRoom
        assertTrue(dialog.error != null)
        assertEquals(false, dialog.isSubmitting)
    }

    @Test
    fun `long press then delete asks before deleting`() = runTest {
        repository.rooms.value = listOf(room("hiking"))
        val vm = viewModel()

        vm.onAction(ChatRoomsAction.OnRoomLongPress("hiking"))
        assertEquals("hiking", vm.state.value.menuRoomId)

        vm.onAction(ChatRoomsAction.OnDeleteClick("hiking"))
        assertEquals(ChatRoomsDialog.ConfirmDelete("hiking", "Hiking"), vm.state.value.dialog)
        assertTrue(repository.deleted.isEmpty())

        vm.onAction(ChatRoomsAction.OnDialogConfirm)
        assertEquals(listOf("hiking"), repository.deleted)
        assertTrue(vm.state.value.rooms.isEmpty())
    }

    @Test
    fun `cancelling the delete keeps the room`() = runTest {
        repository.rooms.value = listOf(room("hiking"))
        val vm = viewModel()
        vm.onAction(ChatRoomsAction.OnDeleteClick("hiking"))
        vm.onAction(ChatRoomsAction.OnDialogDismiss)

        assertTrue(repository.deleted.isEmpty())
        assertNull(vm.state.value.dialog)
    }

    @Test
    fun `search waits for typing to pause, then shows results`() = runTest {
        repository.searchResult = { Result.Success(listOf(RoomSummary("hiking", "Hiking"))) }
        val vm = viewModel()
        vm.onAction(ChatRoomsAction.OnSearchActiveChange(true))
        vm.onAction(ChatRoomsAction.OnSearchQueryChange("hi"))
        vm.onAction(ChatRoomsAction.OnSearchQueryChange("hik"))
        advanceTimeBy(301)

        assertEquals(listOf("hik"), repository.searches)
        assertEquals(listOf("hiking"), vm.state.value.search.results.map { it.roomId })
    }

    @Test
    fun `offline search falls back to joined rooms with an error`() = runTest {
        repository.rooms.value = listOf(room("hiking"), room("books"))
        repository.searchResult = { Result.Error(ChatError.NotConnected) }
        val vm = viewModel()
        vm.onAction(ChatRoomsAction.OnSearchActiveChange(true))
        vm.onAction(ChatRoomsAction.OnSearchQueryChange("hik"))
        advanceTimeBy(301)

        val search = vm.state.value.search
        assertEquals(listOf("hiking"), search.results.map { it.roomId })
        assertTrue(search.results.single().isJoined)
        assertTrue(search.error != null)
    }

    @Test
    fun `restores an open search and a half-typed room name after process death`() = runTest {
        val handle = SavedStateHandle(
            mapOf("chatRooms.searchActive" to true, "chatRooms.searchQuery" to "hik", "chatRooms.createInput" to "Hik")
        )
        val vm = viewModel(savedStateHandle = handle)

        assertEquals("hik", vm.state.value.search.query)
        assertEquals(ChatRoomsDialog.CreateRoom(input = "Hik"), vm.state.value.dialog)
    }
}
