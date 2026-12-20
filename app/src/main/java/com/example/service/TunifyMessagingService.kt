package com.example.service

import android.content.Context
import android.util.Log
import com.example.model.LocalPushAlert
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Handles incoming Firebase Cloud Messaging push alerts for app updates and admin broadcasts,
 * saving them to the local Notification Inbox and triggering outside Android notifications.
 */
class TunifyMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        Log.d(TAG, "FCM registration token refreshed (len=${token.length})")
        subscribeToDefaultTopics()
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        val notif = message.notification
        if (!isBroadcastPayloadActive(data)) return

        val type = data["type"]?.trim().orEmpty()
        val versionTag = data["version"]?.trim() ?: data["versionTag"]?.trim().orEmpty()
        val actionUrl = data["actionUrl"]?.trim() ?: data["apkUrl"]?.trim() ?: data["storeUrl"]?.trim().orEmpty()
        val priority = data["priority"]?.trim().orEmpty().ifBlank {
            if (type.equals("update", ignoreCase = true)) "update" else "important"
        }

        val title = extractBroadcastTitle(notif?.title, data)
        val body = extractBroadcastBody(notif?.body, data)

        if (body.isBlank() && title == "Tunify") return

        val alertId = message.messageId?.takeIf { it.isNotBlank() }
            ?: "fcm_${System.currentTimeMillis()}"

        val store = NotificationInboxStore(applicationContext)
        store.addLocalPushAlert(
            LocalPushAlert(
                id = alertId,
                title = title,
                body = body,
                priority = priority,
                actionUrl = actionUrl,
                versionTag = versionTag,
                receivedAtMs = System.currentTimeMillis()
            )
        )

        val prefs = applicationContext.getSharedPreferences("user_profile_prefs", Context.MODE_PRIVATE)
        val isArabic = prefs.getString("app_language", "ar") != "en"

        if (type.equals("update", ignoreCase = true) || versionTag.isNotBlank()) {
            TunifyNotificationHelper.showUpdateNotification(
                context = applicationContext,
                version = versionTag.ifBlank { "New" },
                changelog = body,
                isArabic = isArabic
            )
        } else {
            TunifyNotificationHelper.showBroadcastNotification(
                context = applicationContext,
                broadcastId = alertId,
                title = title,
                body = body,
                isImportant = priority != "normal"
            )
        }
    }

    companion object {
        private const val TAG = "TunifyMessagingService"

        internal fun isBroadcastPayloadActive(data: Map<String, String>): Boolean {
            val rawActive = data["active"]?.trim() ?: return true
            return !rawActive.equals("false", ignoreCase = true) && rawActive != "0"
        }

        internal fun extractBroadcastTitle(notifTitle: String?, data: Map<String, String>): String {
            return listOf(
                notifTitle,
                data["title"],
                data["heading"],
                data["subject"]
            ).firstOrNull { !it.isNullOrBlank() }?.trim() ?: "Tunify"
        }

        internal fun extractBroadcastBody(notifBody: String?, data: Map<String, String>): String {
            return listOf(
                notifBody,
                data["message"],
                data["body"],
                data["text"],
                data["content"],
                data["description"]
            ).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
        }

        fun subscribeToDefaultTopics() {
            try {
                val messaging = FirebaseMessaging.getInstance()
                messaging.subscribeToTopic("tunify_all")
                messaging.subscribeToTopic("tunify_updates")
            } catch (e: Exception) {
                Log.w(TAG, "FCM topic subscription skipped: ${e.message}")
            }
        }
    }
}
