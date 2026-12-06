package com.example.util

import android.content.Context
import android.util.Log
import com.example.data.repository.MusicRepository

object DatabasePurgeHelper {

    private const val TAG = "DatabasePurgeHelper"
    private const val PREF_PURGED = "sample_songs_purged_v1"

    private val sampleTitles = setOf(
        "midnight echoes",
        "neon horizons",
        "sample track",
        "demo audio",
        "test tone"
    )

    suspend fun purgeSampleSongsIfAny(context: Context, repository: MusicRepository) {
        val prefs = context.getSharedPreferences("tunify_maintenance_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean(PREF_PURGED, false)) return

        try {
            val all = repository.getAllSongsOnce()
            for (song in all) {
                val lowerTitle = song.title.lowercase().trim()
                val isDemoUri = song.localUri.contains("android.resource://", ignoreCase = true) ||
                    song.localUri.contains("sample_", ignoreCase = true)
                if (isDemoUri || sampleTitles.contains(lowerTitle)) {
                    repository.deleteSong(song)
                }
            }
            prefs.edit().putBoolean(PREF_PURGED, true).apply()
        } catch (e: Exception) {
            Log.w(TAG, "Error purging sample songs", e)
        }
    }
}
