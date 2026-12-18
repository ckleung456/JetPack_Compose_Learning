package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus.Failed
import com.example.domain.usecase.UseCaseOutputWithStatus.Progress
import com.example.domain.usecase.UseCaseOutputWithStatus.Success
import com.example.domain.Result
import com.example.feature.chat.FakeChatRepository
import com.example.feature.chat.R
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.RoomResultUi
import com.example.feature.chat.model.domain.RoomSearchResultUi
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.room
import com.example.presentation.model.UiText
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRoomsUseCaseTest {

    private val repository = FakeChatRepository()
    private val useCase = SearchRoomsUseCase(repository)

    private suspend fun search(query: String) = (useCase(query).toList().last() as Success).result

    @Test
    fun `a blank query finds nothing without asking the server`() = runTest {
        assertEquals(RoomSearchResultUi(), search("   "))
        assertTrue(repository.searches.isEmpty())
    }

    @Test
    fun `marks the rooms this device has joined`() = runTest {
        repository.rooms.value = listOf(room("hiking club"))
        repository.searchResult = {
            Result.Success(listOf(RoomSummary("hiking club", "Hiking Club"), RoomSummary("book club", "Book Club")))
        }

        val result = search(" club ")

        assertEquals(listOf("club"), repository.searches)
        assertEquals(
            listOf(RoomResultUi("hiking club", "Hiking Club", isJoined = true), RoomResultUi("book club", "Book Club", isJoined = false)),
            result.results,
        )
        assertEquals(null, result.error)
    }

    @Test
    fun `offline, succeeds with the matching joined rooms and the reason`() = runTest {
        repository.rooms.value = listOf(room("hiking club"), room("books"))
        repository.searchResult = { Result.Error(ChatError.NotConnected) }

        val result = search("HIK")

        assertEquals(listOf(RoomResultUi("hiking club", "Hiking club", isJoined = true)), result.results)
        assertEquals(UiText.StringResource(R.string.chat_error_offline), result.error)
    }
}
