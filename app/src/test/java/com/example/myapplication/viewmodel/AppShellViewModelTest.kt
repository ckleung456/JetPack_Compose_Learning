package com.example.myapplication.viewmodel

import app.cash.turbine.test
import com.example.domain.assistant.AppDestination
import com.example.feature.chat.api.ChatRoute
import com.example.feature.country.api.CountryRoute
import com.example.myapplication.viewmodel.ShellNavigationStep.Back
import com.example.myapplication.viewmodel.ShellNavigationStep.Navigate
import com.example.shared.lib.assistant.AssistantCommandBus
import com.example.shared.lib.assistant.NavigationRequest
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class AppShellViewModelTest {

    private val bus = AssistantCommandBus()
    private val viewModel = AppShellViewModel(bus)

    // Chat notification deep links

    @Test
    fun `from a tab screen, opens the room list and then the room`() = runTest {
        viewModel.onRouteChanged(CountryRoute.Countries)

        viewModel.deepLinkSteps.test {
            viewModel.onChatNotificationOpened("hiking club")

            assertEquals(listOf(Navigate(ChatRoute.Rooms), Navigate(ChatRoute.Room("hiking club"))), awaitItem())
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
    fun `keeps a link that arrives before the UI collects, as when the notification starts the app`() = runTest {
        // No route reported yet: the activity is still being created.
        viewModel.onChatNotificationOpened("hiking club")

        viewModel.deepLinkSteps.test {
            assertEquals(listOf(Navigate(ChatRoute.Rooms), Navigate(ChatRoute.Room("hiking club"))), awaitItem())
        }
    }

    @Test
    fun `a second link before the shell reports back builds on the first`() = runTest {
        viewModel.onChatNotificationOpened("hiking club")
        viewModel.onChatNotificationOpened("book club")
        viewModel.onChatNotificationOpened("book club")

        viewModel.deepLinkSteps.test {
            assertEquals(listOf(Navigate(ChatRoute.Rooms), Navigate(ChatRoute.Room("hiking club"))), awaitItem())
            assertEquals(listOf(Back, Navigate(ChatRoute.Room("book club"))), awaitItem())
            // The third is the room the second already opens.
            expectNoEvents()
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

            assertEquals(listOf(Navigate(ChatRoute.Rooms), Navigate(ChatRoute.Room("hiking club"))), awaitItem())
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
