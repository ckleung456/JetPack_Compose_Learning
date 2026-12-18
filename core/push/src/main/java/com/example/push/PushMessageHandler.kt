package com.example.push

/**
 * Receives push payloads. Features bind their handler with `@IntoSet`; each payload goes to every handler that
 * [canHandle]s it, whichever channel (FCM or HMS) delivered it.
 *
 * Pushes are data-only, so the app always decides what to show, in the foreground and background alike.
 */
interface PushMessageHandler {
    fun canHandle(data: Map<String, String>): Boolean

    suspend fun handle(data: Map<String, String>)
}
