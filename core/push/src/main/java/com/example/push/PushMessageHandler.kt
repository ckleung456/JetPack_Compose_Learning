package com.example.push

/**
 * Receives push payloads. Features bind their handler with `@IntoSet`; each payload goes to every handler that
 * [canHandle]s it, whichever channel delivered it.
 *
 * FCM and HMS pushes are data-only, so the app decides what to show. JPush pushes are notifications, because the
 * Xiaomi/OPPO/vivo/Honor/Meizu channels only deliver those while the app is closed: the system shows them, and the
 * app sees the payload only if it is running. Those payloads carry [KEY_NOTIFICATION_SHOWN] = "true", and handlers
 * should store them without posting a second notification.
 */
interface PushMessageHandler {
    fun canHandle(data: Map<String, String>): Boolean

    suspend fun handle(data: Map<String, String>)

    companion object {
        /** Set to "true" when the push channel has already shown a notification for this payload. */
        const val KEY_NOTIFICATION_SHOWN = "_notificationShown"
    }
}
