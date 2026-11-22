package com.example.feature.assistant.ui.components

object AssistantTestTags {
    const val FAB = "assistant_fab"
    const val PANEL = "assistant_panel"
    const val CLOSE = "assistant_close"
    const val MESSAGES = "assistant_messages"
    const val INPUT = "assistant_input"
    const val SEND = "assistant_send"
    const val THINKING = "assistant_thinking"

    fun message(id: Long) = "assistant_message_$id"
    fun suggestion(index: Int) = "assistant_suggestion_$index"
}
