package com.example.service

import android.content.Context
import com.example.model.LocalPushAlert
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists read/unread notification IDs, deduplication guards for system notifications,
 * and locally received FCM push alerts in SharedPreferences.
 */
class NotificationInboxStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getReadIds(): Set<String> {
        return prefs.getStringSet(KEY_READ_IDS, emptySet())?.toSet() ?: emptySet()
    }

    fun markAsRead(id: String) {
        if (id.isBlank()) return
        val updated = getReadIds().toMutableSet().apply { add(id) }
        prefs.edit().putStringSet(KEY_READ_IDS, updated).apply()
    }

    fun markAllAsRead(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val updated = getReadIds().toMutableSet().apply { addAll(ids.filter { it.isNotBlank() }) }
        prefs.edit().putStringSet(KEY_READ_IDS, updated).apply()
    }

    fun shouldNotifyUpdateVersion(version: String): Boolean {
        val clean = version.trim()
        if (clean.isBlank()) return false
        val last = prefs.getString(KEY_LAST_NOTIFIED_VERSION, "") ?: ""
        return !last.equals(clean, ignoreCase = true)
    }

    fun markUpdateVersionNotified(version: String) {
        val clean = version.trim()
        if (clean.isNotBlank()) {
            prefs.edit().putString(KEY_LAST_NOTIFIED_VERSION, clean).apply()
        }
    }

    fun shouldNotifyBroadcast(broadcastId: String): Boolean {
        if (broadcastId.isBlank()) return false
        val notified = prefs.getStringSet(KEY_NOTIFIED_BROADCASTS, emptySet()) ?: emptySet()
        return !notified.contains(broadcastId)
    }

    fun markBroadcastNotified(broadcastId: String) {
        if (broadcastId.isBlank()) return
        val updated = (prefs.getStringSet(KEY_NOTIFIED_BROADCASTS, emptySet()) ?: emptySet())
            .toMutableSet()
            .apply { add(broadcastId) }
        prefs.edit().putStringSet(KEY_NOTIFIED_BROADCASTS, updated).apply()
    }

    fun getSavedGitHubRepo(): String {
        return prefs.getString(KEY_GITHUB_REPO, "")?.trim() ?: ""
    }

    fun saveGitHubRepo(repoSlug: String) {
        prefs.edit().putString(KEY_GITHUB_REPO, repoSlug.trim()).apply()
    }

    fun getLocalPushAlerts(): List<LocalPushAlert> {
        val raw = prefs.getString(KEY_FCM_ALERTS, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").trim()
                    val title = obj.optString("title", "").trim()
                    val body = listOf("message", "body", "text", "content", "description")
                        .map { obj.optString(it, "").trim() }
                        .firstOrNull { it.isNotBlank() }
                        .orEmpty()
                    if (id.isNotBlank() && (title.isNotBlank() || body.isNotBlank())) {
                        add(
                            LocalPushAlert(
                                id = id,
                                title = title,
                                body = body,
                                priority = obj.optString("priority", "normal"),
                                actionUrl = obj.optString("actionUrl", ""),
                                versionTag = obj.optString("versionTag", ""),
                                receivedAtMs = obj.optLong("receivedAtMs", System.currentTimeMillis())
                            )
                        )
                    }
                }
            }.sortedByDescending { it.receivedAtMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addLocalPushAlert(alert: LocalPushAlert) {
        val existing = getLocalPushAlerts().filterNot { it.id == alert.id }
        val combined = (listOf(alert) + existing).take(30)
        val array = JSONArray()
        combined.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("message", item.body)
                    put("body", item.body)
                    put("priority", item.priority)
                    put("actionUrl", item.actionUrl)
                    put("versionTag", item.versionTag)
                    put("receivedAtMs", item.receivedAtMs)
                }
            )
        }
        prefs.edit().putString(KEY_FCM_ALERTS, array.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "tunify_notifications_inbox"
        private const val KEY_READ_IDS = "read_notification_ids"
        private const val KEY_NOTIFIED_BROADCASTS = "notified_broadcast_ids"
        private const val KEY_LAST_NOTIFIED_VERSION = "last_notified_update_version"
        private const val KEY_GITHUB_REPO = "configured_github_repo"
        private const val KEY_FCM_ALERTS = "local_fcm_push_alerts"
    }
}
