package com.example.service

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
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

object TunifyNotificationHelper {

    const val CHANNEL_UPDATES = "tunify_updates_channel"
    const val CHANNEL_BROADCASTS = "tunify_broadcasts_channel"

    const val EXTRA_OPEN_INBOX = "tunify_extra_open_inbox"
    const val EXTRA_OPEN_UPDATES = "tunify_extra_open_updates"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return

        val updatesChannel = NotificationChannel(
            CHANNEL_UPDATES,
            "Tunify App Updates",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alerts when a new Tunify release or APK update is ready"
        }

        val broadcastsChannel = NotificationChannel(
            CHANNEL_BROADCASTS,
            "Tunify Announcements & Messages",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Global announcements, friend updates, and Tunify alerts"
        }

        manager.createNotificationChannel(updatesChannel)
        manager.createNotificationChannel(broadcastsChannel)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun showUpdateNotification(
        context: Context,
        version: String,
        changelog: String,
        isArabic: Boolean
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val title = if (isArabic) {
            "تحديث جديد لتونيفاي v$version"
        } else {
            "Tunify v$version is ready"
        }
        val body = changelog.ifBlank {
            if (isArabic) {
                "إصدار جديد متاح الآن بمزايا وتحسينات جديدة — اضغط للتحديث."
            } else {
                "A new release with improvements is available — tap to update."
            }
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_INBOX, true)
            putExtra(EXTRA_OPEN_UPDATES, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            2001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(title)
                    .bigText(body)
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(3001, notification)
        }
    }

    fun showBroadcastNotification(
        context: Context,
        broadcastId: String,
        title: String,
        body: String,
        isImportant: Boolean
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val cleanTitle = title.trim().ifBlank { "Tunify" }
        val cleanBody = body.trim()

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_INBOX, true)
        }
        val requestCode = (broadcastId.hashCode() and 0x7FFF) + 4000
        val pendingIntent = PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val priority = if (isImportant) {
            NotificationCompat.PRIORITY_HIGH
        } else {
            NotificationCompat.PRIORITY_DEFAULT
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_BROADCASTS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(cleanTitle)
            .setPriority(priority)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        if (cleanBody.isNotBlank()) {
            builder
                .setContentText(cleanBody)
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .setBigContentTitle(cleanTitle)
                        .bigText(cleanBody)
                )
        }

        val notification = builder.build()

        runCatching {
            NotificationManagerCompat.from(context).notify(requestCode, notification)
        }
    }
}
