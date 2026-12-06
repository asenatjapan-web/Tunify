package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.model.Song
import com.example.ui.theme.TunifyAppTheme

enum class TunifyWidgetShape(
    val providerClass: Class<out AppWidgetProvider>
) {
    COMPACT_PILL(TunifyCompactWidgetProvider::class.java),
    CLASSIC_CARD(TunifyMusicWidgetProvider::class.java),
    SHOWCASE_POSTER(TunifyPosterWidgetProvider::class.java)
}

/**
 * Persistent SharedPreferences bridge between MediaPlaybackService / UI / Theme and all Tunify Home-Screen Widgets.
 * Survives process death, device reboot, and launcher widget refreshes so widgets stay synced with the active track & theme.
 */
object WidgetStateBridge {

    private const val PREFS_NAME = "tunify_widget_state"
    private const val KEY_SONG_ID = "song_id"
    private const val KEY_TITLE = "title"
    private const val KEY_ARTIST = "artist"
    private const val KEY_ALBUM = "album"
    private const val KEY_COVER_URI = "cover_uri"
    private const val KEY_ARTWORK_URL = "artwork_url"
    private const val KEY_LOCAL_URI = "local_uri"
    private const val KEY_SOURCE_URL = "source_url"
    private const val KEY_DURATION_MS = "duration_ms"
    private const val KEY_IS_PLAYING = "is_playing"
    private const val KEY_UPDATED_AT = "updated_at_ms"
    private const val KEY_APP_THEME = "widget_app_theme"

    private const val PROFILE_PREFS = "user_profile_prefs"
    private const val KEY_APP_LANGUAGE = "app_language"
    private const val KEY_PROFILE_THEME = "app_theme"

    data class WidgetPlaybackSnapshot(
        val song: Song?,
        val isPlaying: Boolean,
        val isArabic: Boolean,
        val appTheme: TunifyAppTheme,
        val updatedAtMs: Long
    )

    fun isArabicLanguage(context: Context): Boolean {
        return try {
            val lang = context.applicationContext
                .getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_APP_LANGUAGE, "ar")
            lang != "en"
        } catch (_: Exception) {
            true
        }
    }

    fun saveTheme(context: Context, theme: TunifyAppTheme) {
        try {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_APP_THEME, theme.storageKey)
                .apply()
        } catch (_: Exception) {
        }
    }

    fun loadTheme(context: Context): TunifyAppTheme {
        return try {
            val appCtx = context.applicationContext
            val widgetStored = appCtx
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_APP_THEME, null)
            val profileStored = appCtx
                .getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_PROFILE_THEME, null)
            TunifyAppTheme.fromStorageKey(widgetStored ?: profileStored)
        } catch (_: Exception) {
            TunifyAppTheme.ROYAL_VIOLET
        }
    }

    fun saveState(context: Context, song: Song?, isPlaying: Boolean) {
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val currentTheme = loadTheme(context)
            val editor = prefs.edit()
                .putBoolean(KEY_IS_PLAYING, isPlaying && song != null)
                .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
                .putString(KEY_APP_THEME, currentTheme.storageKey)

            if (song != null) {
                editor
                    .putLong(KEY_SONG_ID, song.id)
                    .putString(KEY_TITLE, song.title)
                    .putString(KEY_ARTIST, song.artist)
                    .putString(KEY_ALBUM, song.album)
                    .putString(KEY_COVER_URI, song.coverUri)
                    .putString(KEY_ARTWORK_URL, song.artworkUrl)
                    .putString(KEY_LOCAL_URI, song.localUri)
                    .putString(KEY_SOURCE_URL, song.sourceUrl)
                    .putLong(KEY_DURATION_MS, song.durationMs)
            }
            editor.apply()
        } catch (_: Exception) {
        }
    }

    fun updatePlayingOnly(context: Context, isPlaying: Boolean) {
        try {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_IS_PLAYING, isPlaying)
                .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
                .apply()
        } catch (_: Exception) {
        }
    }

    fun clearState(context: Context) {
        try {
            val theme = loadTheme(context)
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .putString(KEY_APP_THEME, theme.storageKey)
                .apply()
        } catch (_: Exception) {
        }
    }

    fun loadSnapshot(context: Context): WidgetPlaybackSnapshot {
        val isAr = isArabicLanguage(context)
        val theme = loadTheme(context)
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val title = prefs.getString(KEY_TITLE, null)?.takeIf { it.isNotBlank() }
            val localUri = prefs.getString(KEY_LOCAL_URI, null)?.takeIf { it.isNotBlank() }
            val sourceUrl = prefs.getString(KEY_SOURCE_URL, null)?.takeIf { it.isNotBlank() }
            val song = if (title != null && (localUri != null || sourceUrl != null)) {
                Song(
                    id = prefs.getLong(KEY_SONG_ID, 0L),
                    title = title,
                    artist = prefs.getString(KEY_ARTIST, "") ?: "",
                    album = prefs.getString(KEY_ALBUM, "") ?: "",
                    durationMs = prefs.getLong(KEY_DURATION_MS, 0L),
                    localUri = localUri ?: sourceUrl ?: "",
                    coverUri = prefs.getString(KEY_COVER_URI, null),
                    artworkUrl = prefs.getString(KEY_ARTWORK_URL, null),
                    sourceUrl = sourceUrl
                )
            } else {
                null
            }
            WidgetPlaybackSnapshot(
                song = song,
                isPlaying = prefs.getBoolean(KEY_IS_PLAYING, false) && song != null,
                isArabic = isAr,
                appTheme = theme,
                updatedAtMs = prefs.getLong(KEY_UPDATED_AT, 0L)
            )
        } catch (_: Exception) {
            WidgetPlaybackSnapshot(
                song = null,
                isPlaying = false,
                isArabic = isAr,
                appTheme = theme,
                updatedAtMs = 0L
            )
        }
    }

    fun getActiveWidgetCount(context: Context, shape: TunifyWidgetShape): Int {
        return try {
            val mgr = AppWidgetManager.getInstance(context)
            mgr.getAppWidgetIds(ComponentName(context, shape.providerClass))?.size ?: 0
        } catch (_: Exception) {
            0
        }
    }

    fun getTotalActiveWidgetCount(context: Context): Int {
        return TunifyWidgetShape.entries.sumOf { getActiveWidgetCount(context, it) }
    }

    fun hasActiveWidgetInstances(context: Context): Boolean {
        return getTotalActiveWidgetCount(context) > 0
    }

    fun canRequestPinWidget(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val mgr = context.getSystemService(AppWidgetManager::class.java)
                mgr?.isRequestPinAppWidgetSupported == true
            } catch (_: Exception) {
                false
            }
        } else {
            false
        }
    }

    /**
     * Triggers the native Android 8+ launcher dialog to pin any of the 3 Tunify home-screen widget shapes.
     */
    fun requestPinWidget(context: Context, shape: TunifyWidgetShape): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return try {
            val appWidgetManager = context.getSystemService(AppWidgetManager::class.java) ?: return false
            if (!appWidgetManager.isRequestPinAppWidgetSupported) return false
            val provider = ComponentName(context, shape.providerClass)
            val callbackIntent = Intent(context, shape.providerClass).apply {
                action = TunifyMusicWidgetProvider.ACTION_WIDGET_SYNC
            }
            val successCallback = PendingIntent.getBroadcast(
                context,
                90 + shape.ordinal,
                callbackIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            appWidgetManager.requestPinAppWidget(provider, null, successCallback)
        } catch (_: Exception) {
            false
        }
    }

    fun requestPinTunifyWidget(context: Context): Boolean =
        requestPinWidget(context, TunifyWidgetShape.CLASSIC_CARD)
}
