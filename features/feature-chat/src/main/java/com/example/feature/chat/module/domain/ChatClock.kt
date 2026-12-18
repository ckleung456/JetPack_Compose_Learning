package com.example.feature.chat.module.domain

/** Wall-clock milliseconds; replaced in tests. */
fun interface ChatClock {
    fun now(): Long
}
