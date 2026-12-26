package com.example.feature.chat.ui.rooms

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.example.domain.Result
import com.example.feature.chat.FakeChatNotifier
import com.example.feature.chat.FakeChatRepository
import com.example.auth.model.AuthError
import com.example.feature.chat.MainDispatcherRule
import com.example.feature.chat.R
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.RoomPending
import com.example.feature.chat.model.domain.RoomResultUi
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.model.domain.chats.ChatRoomsAction
import com.example.feature.chat.model.domain.chats.ChatRoomsDialog
import com.example.feature.chat.model.domain.chats.ChatRoomsEvent
import com.example.feature.chat.room
import com.example.feature.chat.testClock
import com.example.feature.chat.usecase.CreateRoomUseCase
import com.example.feature.chat.usecase.DeleteRoomUseCase
import com.example.feature.chat.usecase.JoinRoomUseCase
import com.example.feature.chat.usecase.ObserveConnectionUseCase
import com.example.feature.chat.usecase.ObserveChatAccountUseCase
import com.example.feature.chat.usecase.AskNotificationPermissionOnceUseCase
import com.example.feature.chat.FakeNotificationPermission
import com.example.feature.chat.ProfileGraph
import com.example.auth.mode.AppMode
import com.example.feature.chat.usecase.ObserveRoomsUseCase
import com.example.feature.chat.usecase.RetryRoomUseCase
import com.example.feature.chat.usecase.SearchRoomsUseCase
import com.example.feature.chat.usecase.SignOutUseCase
import com.example.presentation.model.UiText
import kotlinx.coroutines.CompletableDeferred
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
    private val permission = FakeNotificationPermission(granted = true)
    private var graph = ProfileGraph()
    private val account get() = graph.account

    private fun TestScope.viewModel(
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
        mode: AppMode = AppMode.SERVER,
        collect: Boolean = true,
    ): ChatRoomsViewModel {
        if (graph.modes.state.value != mode) graph = ProfileGraph(mode)
        return ChatRoomsViewModel(
            savedStateHandle = savedStateHandle,
            observeRoomsUseCase = ObserveRoomsUseCase(repository, testClock),
            observeAccountUseCase = ObserveChatAccountUseCase(graph.profiles),
            connectionUseCase = ObserveConnectionUseCase(repository),
            createRoomUseCase = CreateRoomUseCase(repository),
            joinRoomUseCase = JoinRoomUseCase(repository),
            searchRoomsUseCase = SearchRoomsUseCase(repository),
            deleteRoomUseCase = DeleteRoomUseCase(repository, notifier),
            retryRoomUseCase = RetryRoomUseCase(repository, notifier),
            displayNameUseCase = graph.setDisplayName(),
            signOutUseCase = SignOutUseCase(account),
            permissionOnceUseCase = AskNotificationPermissionOnceUseCase(permission),
        ).also { vm -> if (collect) backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} } }
    }

    @Test
    fun `shows rooms in the repository's order with unread counts`() = runTest {
        repository.rooms.value = listOf(room("hiking", unread = 2), room("books"))
        val vm = viewModel()

        assertEquals(listOf("hiking", "books"), vm.state.value.rooms.map { it.roomId })
        assertEquals(2, vm.state.value.rooms.first().unreadCount)
    }

    @Test
    fun `shows the account name and never asks for one up front`() = runTest {
        val vm = viewModel()

        assertEquals("Sam", vm.state.value.displayName)
        assertNull(vm.state.value.dialog)
    }

    @Test
    fun `edit name opens prefilled with the account name`() = runTest {
        val vm = viewModel()
        vm.onAction(ChatRoomsAction.OnAccountMenuClick)
        assertTrue(vm.state.value.isAccountMenuOpen)

        vm.onAction(ChatRoomsAction.OnEditNameClick)

        assertEquals(ChatRoomsDialog.EditName(input = "Sam"), vm.state.value.dialog)
        assertFalse(vm.state.value.isAccountMenuOpen)
    }

    @Test
    fun `saving a name closes the dialog`() = runTest {
        val vm = viewModel()
        vm.onAction(ChatRoomsAction.OnEditNameClick)
        vm.onAction(ChatRoomsAction.OnDialogInputChange("Robin"))
        vm.onAction(ChatRoomsAction.OnDialogConfirm)

        assertNull(vm.state.value.dialog)
        assertEquals("Robin", vm.state.value.displayName)
    }

    @Test
    fun `an invalid name keeps the dialog open and says why`() = runTest {
        val vm = viewModel()
        vm.onAction(ChatRoomsAction.OnEditNameClick)
        vm.events.test {
            vm.onAction(ChatRoomsAction.OnDialogInputChange("   "))
            vm.onAction(ChatRoomsAction.OnDialogConfirm)

            assertEquals(
                ChatRoomsEvent.ShowMessage(UiText.StringResource(R.string.chat_error_invalid_name)),
                awaitItem(),
            )
        }
        assertTrue(vm.state.value.dialog is ChatRoomsDialog.EditName)
        assertEquals("Sam", vm.state.value.displayName)
    }

    @Test
    fun `a rename the server refuses keeps the dialog and reports it`() = runTest {
        account.renameResult = Result.Error(AuthError.Network)
        val vm = viewModel()
        vm.onAction(ChatRoomsAction.OnEditNameClick)
        vm.events.test {
            vm.onAction(ChatRoomsAction.OnDialogInputChange("Robin"))
            vm.onAction(ChatRoomsAction.OnDialogConfirm)

            assertEquals(ChatRoomsEvent.ShowMessage(UiText.StringResource(R.string.chat_error_offline)), awaitItem())
        }
        assertEquals(ChatRoomsDialog.EditName(input = "Robin"), vm.state.value.dialog)
    }

    @Test
    fun `sign out asks first, then signs out of this device`() = runTest {
        val vm = viewModel()
        vm.onAction(ChatRoomsAction.OnSignOutClick(everywhere = false))
        assertEquals(ChatRoomsDialog.ConfirmSignOut(everywhere = false), vm.state.value.dialog)

        vm.onAction(ChatRoomsAction.OnDialogConfirm)

        assertEquals(listOf(false), account.signOuts)
        assertNull(vm.state.value.dialog)
    }

    @Test
    fun `signing out everywhere that fails keeps the dialog and says why`() = runTest {
        account.signOutResult = Result.Error(AuthError.Network)
        val vm = viewModel()
        vm.onAction(ChatRoomsAction.OnSignOutClick(everywhere = true))
        vm.events.test {
            vm.onAction(ChatRoomsAction.OnDialogConfirm)

            assertEquals(ChatRoomsEvent.ShowMessage(UiText.StringResource(R.string.chat_error_offline)), awaitItem())
        }
        assertEquals(listOf(true), account.signOuts)
        assertEquals(ChatRoomsDialog.ConfirmSignOut(everywhere = true), vm.state.value.dialog)
    }

    @Test
    fun `cancelling sign out does nothing`() = runTest {
        val vm = viewModel()
        vm.onAction(ChatRoomsAction.OnSignOutClick(everywhere = false))
        vm.onAction(ChatRoomsAction.OnDialogDismiss)

        assertNull(vm.state.value.dialog)
        assertTrue(account.signOuts.isEmpty())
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
    fun `a join on its way shows the room busy, ignores a second tap, and opens the room once the server confirms`() = runTest {
        val gate = CompletableDeferred<Unit>().also { repository.commandGate = it }
        repository.searchResult = { Result.Success(listOf(RoomSummary("books", "Books"))) }
        val vm = viewModel()
        vm.onAction(ChatRoomsAction.OnSearchActiveChange(true))
        vm.onAction(ChatRoomsAction.OnSearchQueryChange("boo"))
        advanceTimeBy(301)
        val result = vm.state.value.search.results.single()

        vm.events.test {
            vm.onAction(ChatRoomsAction.OnSearchResultClick(result))
            vm.onAction(ChatRoomsAction.OnSearchResultClick(result))
            assertEquals(setOf("books"), vm.state.value.busyRoomIds)
            expectNoEvents()

            gate.complete(Unit)
            assertEquals(ChatRoomsEvent.NavigateToRoom("books"), awaitItem())
            expectNoEvents()
        }
        assertEquals(1, repository.joined.size)
        assertTrue(vm.state.value.busyRoomIds.isEmpty())
    }

    @Test
    fun `a join that doesn't reach the server says it's kept, and the room shows pending`() = runTest {
        repository.joinResult = Result.Error(ChatError.NotConnected)
        val vm = viewModel()

        vm.events.test {
            vm.onAction(ChatRoomsAction.OnSearchResultClick(RoomResultUi("books", "Books", isJoined = false)))
            val message = (awaitItem() as ChatRoomsEvent.ShowMessage).message as UiText.StringResource
            assertEquals(R.string.chat_join_pending_message, message.id)
        }
        assertEquals(RoomPending.JOIN, vm.state.value.rooms.single().pending)
        assertTrue(vm.state.value.busyRoomIds.isEmpty())
    }

    @Test
    fun `the delete dialog stays busy until the server confirms, then closes`() = runTest {
        val gate = CompletableDeferred<Unit>().also { repository.commandGate = it }
        repository.rooms.value = listOf(room("hiking"))
        val vm = viewModel()
        vm.onAction(ChatRoomsAction.OnDeleteClick("hiking"))

        vm.onAction(ChatRoomsAction.OnDialogConfirm)
        assertEquals(ChatRoomsDialog.ConfirmDelete("hiking", "Hiking", isSubmitting = true), vm.state.value.dialog)
        vm.onAction(ChatRoomsAction.OnDialogDismiss) // can't be dismissed while busy
        vm.onAction(ChatRoomsAction.OnDialogConfirm) // nor sent twice
        assertTrue(vm.state.value.dialog != null)

        gate.complete(Unit)
        assertNull(vm.state.value.dialog)
        assertEquals(listOf("hiking"), repository.deleted)
        assertTrue(vm.state.value.rooms.isEmpty())
    }

    @Test
    fun `a delete that doesn't reach the server closes the dialog, says it's kept, and the room shows pending`() = runTest {
        repository.deleteResult = Result.Error(ChatError.Timeout)
        repository.rooms.value = listOf(room("hiking"))
        val vm = viewModel()
        vm.onAction(ChatRoomsAction.OnDeleteClick("hiking"))

        vm.events.test {
            vm.onAction(ChatRoomsAction.OnDialogConfirm)
            val message = (awaitItem() as ChatRoomsEvent.ShowMessage).message as UiText.StringResource
            assertEquals(R.string.chat_leave_pending_message, message.id)
        }
        assertNull(vm.state.value.dialog)
        assertEquals(RoomPending.LEAVE, vm.state.value.rooms.single().pending)
    }

    @Test
    fun `tapping a room whose join is pending retries it and opens the room once joined`() = runTest {
        repository.rooms.value = listOf(room("hiking", pending = RoomPending.JOIN))
        val vm = viewModel()

        vm.events.test {
            vm.onAction(ChatRoomsAction.OnRoomClick("hiking"))
            assertEquals(ChatRoomsEvent.NavigateToRoom("hiking"), awaitItem())
        }
        assertEquals(listOf(RoomSummary("hiking", "Hiking")), repository.joined)
        assertNull(vm.state.value.rooms.single().pending)
    }

    @Test
    fun `retry finishes a pending leave without opening anything`() = runTest {
        repository.rooms.value = listOf(room("hiking", pending = RoomPending.LEAVE))
        val vm = viewModel()

        vm.events.test {
            vm.onAction(ChatRoomsAction.OnRetryClick("hiking"))
            expectNoEvents()
        }
        assertEquals(listOf("hiking"), repository.deleted)
        assertTrue(vm.state.value.rooms.isEmpty())
    }

    @Test
    fun `a retry that fails again says why and keeps the room pending`() = runTest {
        repository.rooms.value = listOf(room("hiking", pending = RoomPending.JOIN))
        repository.joinResult = Result.Error(ChatError.NotConnected)
        val vm = viewModel()

        vm.events.test {
            vm.onAction(ChatRoomsAction.OnRetryClick("hiking"))
            val message = (awaitItem() as ChatRoomsEvent.ShowMessage).message as UiText.StringResource
            assertEquals(R.string.chat_join_pending_message, message.id)
        }
        assertEquals(RoomPending.JOIN, vm.state.value.rooms.single().pending)
        assertTrue(vm.state.value.busyRoomIds.isEmpty())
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

    @Test
    fun `without the server, chat asks for a name first and leaving the prompt leaves chat`() = runTest {
        val vm = viewModel(mode = AppMode.LOCAL)

        assertEquals(ChatRoomsDialog.EditName(input = "", isRequired = true), vm.state.value.dialog)
        assertFalse(vm.state.value.canSignOut)
        vm.events.test {
            vm.onAction(ChatRoomsAction.OnDialogDismiss)
            assertEquals(ChatRoomsEvent.NavigateBack, awaitItem())
        }
        // Still required: dismissing doesn't close it.
        assertTrue((vm.state.value.dialog as ChatRoomsDialog.EditName).isRequired)
    }

    @Test
    fun `without the server, saving the required name closes the prompt`() = runTest {
        val vm = viewModel(mode = AppMode.LOCAL)
        vm.onAction(ChatRoomsAction.OnDialogInputChange("Robin"))
        vm.onAction(ChatRoomsAction.OnDialogConfirm)

        assertNull(vm.state.value.dialog)
        assertEquals("Robin", vm.state.value.displayName)
    }

    @Test
    fun `without the server, sign out is not offered`() = runTest {
        val vm = viewModel(mode = AppMode.LOCAL)
        vm.onAction(ChatRoomsAction.OnDialogInputChange("Robin"))
        vm.onAction(ChatRoomsAction.OnDialogConfirm)
        vm.onAction(ChatRoomsAction.OnSignOutClick(everywhere = false))

        assertNull(vm.state.value.dialog)
        assertTrue(account.signOuts.isEmpty())
    }

    @Test
    fun `with the server, sign out is offered`() = runTest {
        assertTrue(viewModel().state.value.canSignOut)
    }

    @Test
    fun `starts observing when the screen first collects the state, and only once`() = runTest {
        permission.granted = false
        repository.rooms.value = listOf(room("hiking"))
        val vm = viewModel(collect = false)
        // Nothing runs before the screen subscribes: no repository reads, the permission ask not used up.
        assertEquals(0, repository.rooms.subscriptionCount.value)
        assertFalse(permission.asked)

        val firstScreen = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        assertEquals(listOf("hiking"), vm.state.value.rooms.map { it.roomId })
        assertTrue(permission.asked)

        // The screen goes away past the 5 s grace and comes back (e.g. the app was in the background).
        firstScreen.cancel()
        advanceTimeBy(6_000)
        repository.rooms.value = listOf(room("hiking"), room("books"))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }

        assertEquals(listOf("hiking", "books"), vm.state.value.rooms.map { it.roomId })
        assertEquals(1, repository.rooms.subscriptionCount.value) // the observers were not started a second time
    }

    @Test
    fun `asks for the notification permission once, when needed`() = runTest {
        permission.granted = false
        val vm = viewModel()
        vm.events.test { assertEquals(ChatRoomsEvent.RequestNotificationPermission, awaitItem()) }
        // Recorded when deciding to ask: nothing has to come back from the screen.
        assertTrue(permission.asked)

        val again = viewModel()
        again.events.test { expectNoEvents() }
    }

    @Test
    fun `two rooms screens opening together ask only once`() = runTest {
        permission.granted = false
        val first = viewModel()
        val second = viewModel()

        first.events.test { assertEquals(ChatRoomsEvent.RequestNotificationPermission, awaitItem()) }
        second.events.test { expectNoEvents() }
    }

    @Test
    fun `does not ask, or use up the ask, while the permission is granted`() = runTest {
        permission.granted = true
        viewModel().events.test { expectNoEvents() }
        assertFalse(permission.asked)
    }
}
