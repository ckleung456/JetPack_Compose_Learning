package com.example.feature.assistant.ui

import androidx.lifecycle.SavedStateHandle
import com.example.domain.assistant.AppDestination
import com.example.domain.assistant.AssistantMessage
import com.example.feature.assistant.MainDispatcherRule
import com.example.feature.assistant.R
import com.example.feature.assistant.TestSkill
import com.example.feature.assistant.domain.AssistantActionExecutor
import com.example.feature.assistant.domain.AssistantConfig
import com.example.feature.assistant.domain.AssistantEngine
import com.example.feature.assistant.domain.AssistantSuggestion
import com.example.feature.assistant.fakeFeature
import com.example.feature.assistant.model.AssistantAction
import com.example.feature.assistant.nlu.AssistantArgumentValidator
import com.example.feature.assistant.nlu.FtsIntentResolver
import com.example.feature.assistant.nlu.ResolverConfig
import com.example.feature.assistant.testCatalog
import com.example.feature.assistant.ui.viewmodel.AssistantViewModel
import com.example.shared.lib.assistant.AssistantCommandBus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class AssistantViewModelTest {
    @get:Rule
    val mainRule = MainDispatcherRule()

    private val bus = AssistantCommandBus()
    private val catalog = testCatalog()
    private val engine = AssistantEngine(
        FtsIntentResolver(catalog, ResolverConfig()),
        AssistantActionExecutor(bus, catalog, AssistantArgumentValidator(), AssistantConfig(commandTimeout = 5.seconds)),
        catalog,
        bus,
    )

    private fun viewModel(savedStateHandle: SavedStateHandle = SavedStateHandle()) = AssistantViewModel(savedStateHandle, engine)

    private fun AssistantViewModel.say(text: String) {
        onAction(AssistantAction.OnInputChange(text))
        onAction(AssistantAction.OnSend)
    }

    private val AssistantViewModel.texts get() = uiState.value.messages.map { it.fromUser to it.message }

    @Test
    fun `starts closed with a greeting and starter chips`() {
        val state = viewModel().uiState.value
        assertFalse(state.isOpen)
        assertEquals(listOf(false to AssistantMessage.Resource(R.string.assistant_greeting)), state.messages.map { it.fromUser to it.message })
        assertEquals(AssistantEngine.starterSuggestions, state.suggestions)
    }

    @Test
    fun `the button opens and closes the chat`() {
        val vm = viewModel()
        vm.onAction(AssistantAction.OnFabClick)
        assertTrue(vm.uiState.value.isOpen)
        vm.onAction(AssistantAction.OnDismiss)
        assertFalse(vm.uiState.value.isOpen)
    }

    @Test
    fun `sending shows the message and the reply, and clears the input`() = runTest(mainRule.dispatcher) {
        backgroundScope.fakeFeature(bus, AppDestination.BUSINESS)
        val vm = viewModel()
        vm.say("  look for businesses starting with ab ")

        assertEquals(
            listOf(true to AssistantMessage.Text("look for businesses starting with ab"), false to AssistantMessage.Text("done ${TestSkill.SEARCH_THINGS}")),
            vm.texts.drop(1)
        )
        assertEquals("", vm.uiState.value.input)
        assertFalse(vm.uiState.value.isThinking)
        assertTrue(vm.uiState.value.suggestions.isEmpty())
    }

    @Test
    fun `blank input is not sent`() {
        val vm = viewModel()
        vm.say("   ")
        assertEquals(1, vm.uiState.value.messages.size)
        assertFalse(vm.uiState.value.canSend)
    }

    @Test
    fun `a follow-up question is answered by the next message`() = runTest(mainRule.dispatcher) {
        val handled = mutableListOf<com.example.domain.assistant.AssistantCommand>()
        backgroundScope.fakeFeature(bus, AppDestination.BUSINESS, handled)
        val vm = viewModel()
        vm.say("search businesses")
        assertEquals(false to AssistantMessage.Text("What should I search for?"), vm.texts.last())

        vm.say("golden boy")
        assertEquals(listOf(mapOf("query" to "golden boy")), handled.map { it.args })
    }

    @Test
    fun `tapping a choice runs it`() = runTest(mainRule.dispatcher) {
        val handled = mutableListOf<com.example.domain.assistant.AssistantCommand>()
        backgroundScope.fakeFeature(bus, AppDestination.DOORDASH, handled)
        val vm = viewModel()
        vm.say("open zebrano")
        val choice = vm.uiState.value.suggestions.filterIsInstance<AssistantSuggestion.Choose>().first { it.functionId == TestSkill.OPEN_THING }

        vm.onAction(AssistantAction.OnSuggestionClick(choice, "Open a restaurant"))
        assertEquals(true to AssistantMessage.Text("Open a restaurant"), vm.texts[vm.texts.size - 2])
        assertEquals(listOf(TestSkill.OPEN_THING), handled.map { it.functionId })
    }

    @Test
    fun `tapping a starter sends its text`() = runTest(mainRule.dispatcher) {
        val vm = viewModel()
        vm.onAction(AssistantAction.OnSuggestionClick(AssistantEngine.starterSuggestions.first(), "Open business"))
        assertEquals(false to AssistantMessage.Resource(R.string.assistant_opened_business), vm.texts.last())
    }

    @Test
    fun `the conversation and an open question survive process death`() = runTest(mainRule.dispatcher) {
        val saved = SavedStateHandle()
        val vm = viewModel(saved)
        vm.onAction(AssistantAction.OnFabClick)
        vm.say("search businesses")

        val restored = viewModel(saved)
        assertTrue(restored.uiState.value.isOpen)
        assertEquals(vm.uiState.value.messages, restored.uiState.value.messages)

        backgroundScope.fakeFeature(bus, AppDestination.BUSINESS)
        restored.say("golden boy")
        assertEquals(false to AssistantMessage.Text("done ${TestSkill.SEARCH_THINGS}"), restored.texts.last())
    }
}
