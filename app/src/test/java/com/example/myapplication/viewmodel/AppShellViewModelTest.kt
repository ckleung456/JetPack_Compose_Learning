package com.example.myapplication.viewmodel

import app.cash.turbine.test
import com.example.domain.assistant.AppDestination
import com.example.feature.chat.api.ChatRoute
import com.example.feature.country.api.CountryRoute
import com.example.myapplication.model.domain.ShellNavigationStep.Back
import com.example.myapplication.model.domain.ShellNavigationStep.Navigate
import com.example.shared.lib.assistant.AssistantCommandBus
import com.example.shared.lib.assistant.NavigationRequest
import com.example.feature.chat.api.JoinedChatRooms
import com.example.myapplication.usecase.OpenChatRoomUseCase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppShellViewModelTest {

    /** The rooms on this device. */
    private val joined = mutableSetOf("hiking club", "book club")
    private val rooms = object : JoinedChatRooms {
        override suspend fun isJoined(roomId: String) = roomId in joined
    }
    private val bus = AssistantCommandBus()
    private lateinit var viewModel: AppShellViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        viewModel = AppShellViewModel(bus, OpenChatRoomUseCase(rooms))
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    // Chat notification deep links

    @Test
    fun `from a tab screen, opens the room list and then the room`() = runTest {
        viewModel.onRouteChanged(CountryRoute.Countries)

        viewModel.deepLinkSteps.test {
            viewModel.onChatNotificationOpened("hiking club")

            assertEquals(
                listOf(Navigate(ChatRoute.Rooms), Navigate(ChatRoute.Room("hiking club"))),
                awaitItem()
            )
        }
    }

    @Test
    fun `from the room list, opens just the room`() = runTest {
        viewModel.onRouteChanged(ChatRoute.Rooms)

        viewModel.deepLinkSteps.test {
            viewModel.onChatNotificationOpened("hiking club")

            assertEquals(listOf(Navigate(ChatRoute.Room("hiking club"))), awaitItem())
        }
    }

    @Test
    fun `from another room, replaces it instead of stacking rooms`() = runTest {
        viewModel.onRouteChanged(ChatRoute.Room("book club"))

        viewModel.deepLinkSteps.test {
            viewModel.onChatNotificationOpened("hiking club")

            assertEquals(listOf(Back, Navigate(ChatRoute.Room("hiking club"))), awaitItem())
        }
    }

    @Test
    fun `does nothing when that room is already showing`() = runTest {
        viewModel.onRouteChanged(ChatRoute.Room("hiking club"))

        viewModel.deepLinkSteps.test {
            viewModel.onChatNotificationOpened("hiking club")

            expectNoEvents()
        }
    }

    @Test
    fun `ignores intents without a room id`() = runTest {
        viewModel.deepLinkSteps.test {
            viewModel.onChatNotificationOpened(null)
            viewModel.onChatNotificationOpened("")
            viewModel.onChatNotificationOpened("  ")

            expectNoEvents()
        }
    }

    @Test
    fun `ignores rooms the user doesn't have, so another app can't open any room id`() = runTest {
        viewModel.onRouteChanged(CountryRoute.Countries)

        viewModel.deepLinkSteps.test {
            viewModel.onChatNotificationOpened("someone else's room")
            viewModel.onChatNotificationOpened("x".repeat(500))

            expectNoEvents()
        }
    }

    @Test
    fun `a room left since the notification was posted isn't opened`() = runTest {
        joined -= "hiking club"

        viewModel.deepLinkSteps.test {
            viewModel.onChatNotificationOpened("hiking club")
            viewModel.onChatNotificationOpened("book club")

            // Only the second link: the room still on this device.
            assertEquals(
                listOf(Navigate(ChatRoute.Rooms), Navigate(ChatRoute.Room("book club"))),
                awaitItem()
            )
            expectNoEvents()
        }
    }

    @Test
    fun `keeps a link that arrives before the UI collects, as when the notification starts the app`() =
        runTest {
            // No route reported yet: the activity is still being created.
            viewModel.onChatNotificationOpened("hiking club")

            viewModel.deepLinkSteps.test {
                assertEquals(
                    listOf(
                        Navigate(ChatRoute.Rooms),
                        Navigate(ChatRoute.Room("hiking club"))
                    ), awaitItem()
                )
            }
        }

    @Test
    fun `a second link before the shell reports back builds on the first`() = runTest {
        viewModel.onChatNotificationOpened("hiking club")
        viewModel.onChatNotificationOpened("book club")
        viewModel.onChatNotificationOpened("book club")

        viewModel.deepLinkSteps.test {
            assertEquals(
                listOf(Navigate(ChatRoute.Rooms), Navigate(ChatRoute.Room("hiking club"))),
                awaitItem()
            )
            assertEquals(listOf(Back, Navigate(ChatRoute.Room("book club"))), awaitItem())
            // The third is the room the second already opens.
            expectNoEvents()
        }
    }

    @Test
    fun `links stay in the order they were tapped when checking a room takes a while`() = runTest {
        // On a device the check is a database query, so it suspends; the first one here waits for the gate.
        val gate = CompletableDeferred<Unit>()
        val slowFirst = object : JoinedChatRooms {
            override suspend fun isJoined(roomId: String): Boolean {
                if (roomId == "hiking club") gate.await()
                return roomId in joined
            }
        }
        val viewModel = AppShellViewModel(bus, OpenChatRoomUseCase(slowFirst))

        viewModel.deepLinkSteps.test {
            viewModel.onChatNotificationOpened("hiking club")
            viewModel.onChatNotificationOpened("book club")
            expectNoEvents() // the second waits for the first

            gate.complete(Unit)
            assertEquals(
                listOf(Navigate(ChatRoute.Rooms), Navigate(ChatRoute.Room("hiking club"))),
                awaitItem()
            )
            assertEquals(listOf(Back, Navigate(ChatRoute.Room("book club"))), awaitItem())
        }
    }

    @Test
    fun `follows the reported route after the user navigates away`() = runTest {
        viewModel.deepLinkSteps.test {
            viewModel.onChatNotificationOpened("hiking club")
            awaitItem()
            // The user went back to a tab screen; the same notification is tapped again.
            viewModel.onRouteChanged(CountryRoute.Countries)
            viewModel.onChatNotificationOpened("hiking club")

            assertEquals(
                listOf(Navigate(ChatRoute.Rooms), Navigate(ChatRoute.Room("hiking club"))),
                awaitItem()
            )
        }
    }

    // Assistant bridge

    @Test
    fun `tells the assistant which tab is showing`() {
        viewModel.onTabChanged(AppDestination.BUSINESS)
        assertEquals(AppDestination.BUSINESS, bus.currentDestination.value)

        viewModel.onTabChanged(null)
        assertEquals(null, bus.currentDestination.value)
    }

    @Test
    fun `passes on the assistant's navigation requests`() = runTest {
        viewModel.navigationRequests.test {
            bus.navigate(NavigationRequest.Back)

            assertEquals(NavigationRequest.Back, awaitItem())
        }
    }
}
