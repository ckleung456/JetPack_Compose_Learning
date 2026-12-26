package com.example.feature.chat.module.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import com.example.feature.chat.R
import com.example.feature.chat.api.ChatDeepLink
import com.example.feature.chat.model.domain.ChatMessage
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Shows one conversation-style notification per room; tapping it opens the room. */
interface ChatNotifier {
    fun showMessage(roomName: String, message: ChatMessage)
    fun cancel(roomId: String)

    /** Removes every chat notification (on sign out). */
    fun cancelAll()
}

@Singleton
class AndroidChatNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
) : ChatNotifier {
    companion object {
        private const val CHANNEL_ID = "chat_messages"
        private const val NOTIFICATION_ID = 1001
    }

    private val manager = NotificationManagerCompat.from(context)

    override fun showMessage(roomName: String, message: ChatMessage) {
        if (!canNotify()) return
        ensureChannel()

        val sender =
            Person.Builder().setName(message.senderName.ifBlank { "?" }).setKey(message.senderId)
                .build()
        val me = Person.Builder().setName(context.getString(R.string.chat_you)).build()
        // Append to the room's existing notification so it reads as a conversation.
        val style = manager.activeNotifications
            .firstOrNull { it.tag == message.roomId && it.id == NOTIFICATION_ID }
            ?.let { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(it.notification) }
            ?: NotificationCompat.MessagingStyle(me)
        style.setConversationTitle(roomName).setGroupConversation(true)
        style.addMessage(message.text, message.sentAt, sender)

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(openRoomIntent(message.roomId))
            .build()
        try {
            manager.notify(message.roomId, NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Permission revoked between the check and the call.
        }
    }

    override fun cancel(roomId: String) = manager.cancel(roomId, NOTIFICATION_ID)

    override fun cancelAll() {
        manager.activeNotifications.filter { it.id == NOTIFICATION_ID }
            .forEach { manager.cancel(it.tag, NOTIFICATION_ID) }
    }

    private fun canNotify(): Boolean =
        manager.areNotificationsEnabled() &&
                (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) ==
                        PackageManager.PERMISSION_GRANTED)

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.chat_notification_channel),
            NotificationManager.IMPORTANCE_HIGH,
        )
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /** Launches the app (whatever its launcher activity is) with the room to open. */
    private fun openRoomIntent(roomId: String): PendingIntent? {
        val launch =
            context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        launch.putExtra(ChatDeepLink.EXTRA_ROOM_ID, roomId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context,
            roomId.hashCode(),
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
