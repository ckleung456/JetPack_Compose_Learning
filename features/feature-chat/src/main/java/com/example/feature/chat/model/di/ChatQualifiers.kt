package com.example.feature.chat.model.di

import javax.inject.Qualifier

/** App-lifetime scope for chat background work (socket upkeep, ack timeouts). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ChatScope
