package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import com.example.MainActivity
import com.example.R
import com.example.model.Song
import com.example.service.MediaPlaybackService
import com.example.ui.theme.TunifyAppTheme
import com.example.util.ArtistNormalizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

class TunifyMusicWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        updateShapeWidgets(context, appWidgetManager, appWidgetIds, TunifyWidgetShape.CLASSIC_CARD)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        handleWidgetAction(context, intent.action)
    }

    companion object {
        const val ACTION_WIDGET_PLAY_PAUSE = "com.example.widget.ACTION_WIDGET_PLAY_PAUSE"
        const val ACTION_WIDGET_NEXT = "com.example.widget.ACTION_WIDGET_NEXT"
        const val ACTION_WIDGET_PREV = "com.example.widget.ACTION_WIDGET_PREV"
        const val ACTION_WIDGET_SYNC = "com.example.widget.ACTION_WIDGET_SYNC"
        const val EXTRA_OPEN_NOW_PLAYING = "com.example.widget.EXTRA_OPEN_NOW_PLAYING"

        private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val artClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()

        @Volatile
        private var cachedArtUri: String? = null

        @Volatile
        private var cachedArtBitmap: Bitmap? = null

        data class WidgetThemeStyle(
            val gradientStart: Int,
            val gradientMid: Int,
            val gradientEnd: Int,
            val borderColor: Int,
            val accentColor: Int,
            val playIconTint: Int,
            val statusTextColor: Int
        )

        fun resolveWidgetThemeStyle(appTheme: TunifyAppTheme, coverTint: Int? = null): WidgetThemeStyle {
            val base = when (appTheme) {
                TunifyAppTheme.ROYAL_VIOLET -> WidgetThemeStyle(
                    gradientStart = 0xFF341E68.toInt(),
                    gradientMid = 0xFF1D1236.toInt(),
                    gradientEnd = 0xFF0C0714.toInt(),
                    borderColor = 0xFF8B5CF6.toInt(),
                    accentColor = 0xFF8B5CF6.toInt(),
                    playIconTint = 0xFFFFFFFF.toInt(),
                    statusTextColor = 0xFFDDD6FE.toInt()
                )
                TunifyAppTheme.SPOTIFY_OBSIDIAN -> WidgetThemeStyle(
                    gradientStart = 0xFF0F3F26.toInt(),
                    gradientMid = 0xFF102119.toInt(),
                    gradientEnd = 0xFF0A0F0C.toInt(),
                    borderColor = 0xFF1DB954.toInt(),
                    accentColor = 0xFF1DB954.toInt(),
                    playIconTint = 0xFF06120A.toInt(),
                    statusTextColor = 0xFF86EFAC.toInt()
                )
                TunifyAppTheme.MIDNIGHT_CYAN -> WidgetThemeStyle(
                    gradientStart = 0xFF0B3752.toInt(),
                    gradientMid = 0xFF0D1D2F.toInt(),
                    gradientEnd = 0xFF060C16.toInt(),
                    borderColor = 0xFF00E5FF.toInt(),
                    accentColor = 0xFF00E5FF.toInt(),
                    playIconTint = 0xFF04151F.toInt(),
                    statusTextColor = 0xFFA5F3FC.toInt()
                )
            }
            if (coverTint == null) return base
            return base.copy(
                gradientStart = ColorUtils.blendARGB(base.gradientStart, coverTint, 0.28f),
                gradientMid = ColorUtils.blendARGB(base.gradientMid, coverTint, 0.14f),
                borderColor = ColorUtils.blendARGB(base.borderColor, coverTint, 0.24f)
            )
        }

        internal fun handleWidgetAction(context: Context, action: String?) {
            when (action) {
                ACTION_WIDGET_PLAY_PAUSE -> {
                    startMediaService(
                        context,
                        Intent(context, MediaPlaybackService::class.java).apply {
                            this.action = MediaPlaybackService.ACTION_TOGGLE_PLAY_PAUSE
                        }
                    )
                }
                ACTION_WIDGET_NEXT -> {
                    startMediaService(
                        context,
                        Intent(context, MediaPlaybackService::class.java).apply {
                            this.action = MediaPlaybackService.ACTION_NEXT
                        }
                    )
                }
                ACTION_WIDGET_PREV -> {
                    startMediaService(
                        context,
                        Intent(context, MediaPlaybackService::class.java).apply {
                            this.action = MediaPlaybackService.ACTION_PREVIOUS
                        }
                    )
                }
                ACTION_WIDGET_SYNC -> {
                    syncWidgetFromBridge(context)
                }
            }
        }

        private fun startMediaService(context: Context, serviceIntent: Intent) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(serviceIntent)
                } else {
                    context.startService(serviceIntent)
                }
            } catch (_: Exception) {
                try {
                    context.startService(serviceIntent)
                } catch (_: Exception) {
                }
            }
        }

        fun updateWidget(context: Context, song: Song?, isPlaying: Boolean) {
            if (song != null) {
                WidgetStateBridge.saveState(context, song, isPlaying)
            } else {
                WidgetStateBridge.updatePlayingOnly(context, false)
            }
            syncWidgetFromBridge(context)
        }

        fun clearWidget(context: Context) {
            WidgetStateBridge.clearState(context)
            cachedArtUri = null
            cachedArtBitmap = null
            syncWidgetFromBridge(context)
        }

        fun syncWidgetFromBridge(context: Context) {
            try {
                val appContext = context.applicationContext
                val appWidgetManager = AppWidgetManager.getInstance(appContext)
                for (shape in TunifyWidgetShape.entries) {
                    val component = ComponentName(appContext, shape.providerClass)
                    val ids = appWidgetManager.getAppWidgetIds(component) ?: continue
                    if (ids.isNotEmpty()) {
                        updateShapeWidgets(appContext, appWidgetManager, ids, shape)
                    }
                }
            } catch (_: Exception) {
            }
        }

        internal fun updateShapeWidgets(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray,
            shape: TunifyWidgetShape
        ) {
            val snapshot = WidgetStateBridge.loadSnapshot(context)
            for (appWidgetId in appWidgetIds) {
                updateAppWidget(
                    context = context,
                    appWidgetManager = appWidgetManager,
                    appWidgetId = appWidgetId,
                    shape = shape,
                    song = snapshot.song,
                    isPlaying = snapshot.isPlaying,
                    isArabic = snapshot.isArabic,
                    appTheme = snapshot.appTheme
                )
            }
        }

        private fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            shape: TunifyWidgetShape,
            song: Song?,
            isPlaying: Boolean,
            isArabic: Boolean,
            appTheme: TunifyAppTheme
        ) {
            val coverUri = song?.coverUri?.takeIf { it.isNotBlank() } ?: song?.artworkUrl?.takeIf { it.isNotBlank() }
            val immediateBitmap: Bitmap? = when {
                coverUri == null -> null
                coverUri == cachedArtUri && cachedArtBitmap != null && !cachedArtBitmap!!.isRecycled -> cachedArtBitmap
                coverUri.startsWith("content://") || coverUri.startsWith("file://") || coverUri.startsWith("/") -> {
                    decodeLocalWidgetBitmap(context, coverUri)?.also {
                        cachedArtUri = coverUri
                        cachedArtBitmap = it
                    }
                }
                else -> null
            }

            val initialViews = buildPopulatedRemoteViews(
                context = context,
                song = song,
                isPlaying = isPlaying,
                isArabic = isArabic,
                albumBitmap = immediateBitmap,
                shape = shape,
                appTheme = appTheme
            )
            appWidgetManager.updateAppWidget(appWidgetId, initialViews)

            if (coverUri != null && immediateBitmap == null &&
                (coverUri.startsWith("http://") || coverUri.startsWith("https://"))
            ) {
                widgetScope.launch {
                    val fetched = fetchAndScaleRemoteBitmap(coverUri)
                    if (fetched != null) {
                        cachedArtUri = coverUri
                        cachedArtBitmap = fetched
                        val latest = WidgetStateBridge.loadSnapshot(context)
                        val latestCover = latest.song?.coverUri?.takeIf { it.isNotBlank() }
                            ?: latest.song?.artworkUrl?.takeIf { it.isNotBlank() }
                        if (latestCover == coverUri) {
                            val updatedViews = buildPopulatedRemoteViews(
                                context = context,
                                song = latest.song,
                                isPlaying = latest.isPlaying,
                                isArabic = latest.isArabic,
                                albumBitmap = fetched,
                                shape = shape,
                                appTheme = latest.appTheme
                            )
                            appWidgetManager.updateAppWidget(appWidgetId, updatedViews)
                        }
                    }
                }
            }
        }

        internal fun buildPopulatedRemoteViews(
            context: Context,
            song: Song?,
            isPlaying: Boolean,
            isArabic: Boolean,
            albumBitmap: Bitmap?,
            shape: TunifyWidgetShape = TunifyWidgetShape.CLASSIC_CARD,
            appTheme: TunifyAppTheme = WidgetStateBridge.loadTheme(context)
        ): RemoteViews {
            val layoutId = when (shape) {
                TunifyWidgetShape.COMPACT_PILL -> R.layout.widget_music_compact
                TunifyWidgetShape.CLASSIC_CARD -> R.layout.widget_music_player
                TunifyWidgetShape.SHOWCASE_POSTER -> R.layout.widget_music_poster
            }
            val views = RemoteViews(context.packageName, layoutId)

            val coverDominant = albumBitmap?.let { extractSimpleDominantColor(it) }
            val style = resolveWidgetThemeStyle(appTheme, coverDominant)

            // Dynamic theme-synced rounded card gradient + border + accent play button + status dot
            val (bgW, bgH) = when (shape) {
                TunifyWidgetShape.COMPACT_PILL -> 420 to 136
                TunifyWidgetShape.CLASSIC_CARD -> 640 to 168
                TunifyWidgetShape.SHOWCASE_POSTER -> 360 to 360
            }
            createCardBackgroundBitmap(bgW, bgH, 44f, style)?.let { bgBmp ->
                views.setImageViewBitmap(R.id.widget_bg_image, bgBmp)
            }
            createCircleBitmap(88, style.accentColor)?.let { playBgBmp ->
                views.setImageViewBitmap(R.id.widget_play_btn_bg, playBgBmp)
            }
            createCircleBitmap(16, style.accentColor)?.let { dotBmp ->
                views.setImageViewBitmap(R.id.widget_status_dot, dotBmp)
            }

            val statusLabel = when {
                song != null && isPlaying -> if (isArabic) "قيد التشغيل الآن" else "NOW PLAYING"
                song != null && !isPlaying -> if (isArabic) "متوقف مؤقتاً" else "PAUSED"
                else -> "TUNIFY"
            }
            views.setTextViewText(R.id.widget_app_label, statusLabel)
            views.setTextColor(R.id.widget_app_label, style.statusTextColor)

            if (song != null) {
                val displayTitle = song.title.trim().ifBlank { "Tunify" }
                val rawArtist = song.artist.trim()
                val displayArtist = if (rawArtist.isBlank() || ArtistNormalizer.isUnknownArtist(rawArtist)) {
                    if (isArabic) "فنان غير معروف" else "Unknown Artist"
                } else {
                    rawArtist
                }
                views.setTextViewText(R.id.widget_song_title, displayTitle)
                if (shape != TunifyWidgetShape.COMPACT_PILL) {
                    views.setTextViewText(R.id.widget_song_artist, displayArtist)
                }
            } else {
                views.setTextViewText(
                    R.id.widget_song_title,
                    if (isArabic) "لا توجد أغنية قيد التشغيل" else "No track playing"
                )
                if (shape != TunifyWidgetShape.COMPACT_PILL) {
                    views.setTextViewText(
                        R.id.widget_song_artist,
                        if (isArabic) "اضغط لفتح تونيفاي" else "Tap to open Tunify"
                    )
                }
            }

            if (albumBitmap != null && !albumBitmap.isRecycled) {
                views.setImageViewBitmap(R.id.widget_album_art, albumBitmap)
            } else {
                views.setImageViewResource(R.id.widget_album_art, R.drawable.tunify_original_logo)
            }

            val playPauseIcon = if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
            views.setImageViewResource(R.id.widget_btn_play_pause, playPauseIcon)
            views.setInt(R.id.widget_btn_play_pause, "setColorFilter", style.playIconTint)

            val reqBase = shape.ordinal * 20
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_NOW_PLAYING, song != null)
            }
            val openAppPendingIntent = PendingIntent.getActivity(
                context,
                reqBase,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openAppPendingIntent)
            views.setOnClickPendingIntent(R.id.widget_album_art, openAppPendingIntent)
            views.setOnClickPendingIntent(R.id.widget_info_container, openAppPendingIntent)

            val providerClass = shape.providerClass
            val playPauseIntent = Intent(context, providerClass).apply {
                action = ACTION_WIDGET_PLAY_PAUSE
            }
            views.setOnClickPendingIntent(
                R.id.widget_btn_play_pause,
                PendingIntent.getBroadcast(
                    context,
                    reqBase + 1,
                    playPauseIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )

            if (shape != TunifyWidgetShape.COMPACT_PILL) {
                val nextIntent = Intent(context, providerClass).apply {
                    action = ACTION_WIDGET_NEXT
                }
                views.setOnClickPendingIntent(
                    R.id.widget_btn_next,
                    PendingIntent.getBroadcast(
                        context,
                        reqBase + 2,
                        nextIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )

                val prevIntent = Intent(context, providerClass).apply {
                    action = ACTION_WIDGET_PREV
                }
                views.setOnClickPendingIntent(
                    R.id.widget_btn_prev,
                    PendingIntent.getBroadcast(
                        context,
                        reqBase + 3,
                        prevIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            }

            return views
        }

        private fun createCardBackgroundBitmap(
            width: Int,
            height: Int,
            radius: Float,
            style: WidgetThemeStyle
        ): Bitmap? {
            return try {
                val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                val rect = RectF(2f, 2f, width - 2f, height - 2f)
                val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        0f, 0f, width.toFloat(), height.toFloat(),
                        intArrayOf(style.gradientStart, style.gradientMid, style.gradientEnd),
                        floatArrayOf(0f, 0.55f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(rect, radius, radius, fillPaint)

                val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.STROKE
                    strokeWidth = 3f
                    color = ColorUtils.setAlphaComponent(style.borderColor, 130)
                }
                canvas.drawRoundRect(rect, radius, radius, strokePaint)
                bmp
            } catch (_: Exception) {
                null
            }
        }

        private fun createCircleBitmap(sizePx: Int, color: Int): Bitmap? {
            return try {
                val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                }
                val r = sizePx / 2f
                canvas.drawCircle(r, r, r, paint)
                bmp
            } catch (_: Exception) {
                null
            }
        }

        private fun extractSimpleDominantColor(bitmap: Bitmap): Int? {
            return try {
                if (bitmap.isRecycled) return null
                val scaled = Bitmap.createScaledBitmap(bitmap, 8, 8, true)
                var rSum = 0L
                var gSum = 0L
                var bSum = 0L
                var count = 0
                for (y in 0 until 8) {
                    for (x in 0 until 8) {
                        val px = scaled.getPixel(x, y)
                        val r = Color.red(px)
                        val g = Color.green(px)
                        val b = Color.blue(px)
                        val luma = 0.299f * r + 0.587f * g + 0.114f * b
                        if (luma in 30f..225f) {
                            rSum += r
                            gSum += g
                            bSum += b
                            count++
                        }
                    }
                }
                if (scaled !== bitmap) scaled.recycle()
                if (count == 0) null
                else Color.rgb((rSum / count).toInt(), (gSum / count).toInt(), (bSum / count).toInt())
            } catch (_: Exception) {
                null
            }
        }

        private fun decodeLocalWidgetBitmap(context: Context, coverUri: String): Bitmap? {
            return try {
                val raw = when {
                    coverUri.startsWith("content://") -> {
                        val uri = Uri.parse(coverUri)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                                val maxDim = maxOf(info.size.width, info.size.height)
                                if (maxDim > 220) {
                                    val ratio = 220f / maxDim.toFloat()
                                    decoder.setTargetSize(
                                        (info.size.width * ratio).toInt().coerceAtLeast(1),
                                        (info.size.height * ratio).toInt().coerceAtLeast(1)
                                    )
                                }
                                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                            }
                        } else {
                            @Suppress("DEPRECATION")
                            MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
                        }
                    }
                    else -> {
                        val file = File(coverUri.removePrefix("file://"))
                        if (!file.exists()) return null
                        decodeSampledFile(file.absolutePath, 220)
                    }
                }
                raw?.let { scaleAndRoundForWidget(it, 200, 24f) }
            } catch (_: Exception) {
                null
            }
        }

        private fun fetchAndScaleRemoteBitmap(url: String): Bitmap? {
            return try {
                val request = Request.Builder().url(url).build()
                artClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return null
                    val bytes = response.body?.bytes() ?: return null
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, 220, 220)
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
                    scaleAndRoundForWidget(decoded, 200, 24f)
                }
            } catch (_: Exception) {
                null
            }
        }

        private fun decodeSampledFile(path: String, reqSize: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, reqSize, reqSize)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            return BitmapFactory.decodeFile(path, opts)
        }

        private fun calculateInSampleSize(width: Int, height: Int, reqW: Int, reqH: Int): Int {
            var inSampleSize = 1
            if (height > reqH || width > reqW) {
                val halfH = height / 2
                val halfW = width / 2
                while ((halfH / inSampleSize) >= reqH && (halfW / inSampleSize) >= reqW) {
                    inSampleSize *= 2
                }
            }
            return inSampleSize.coerceAtLeast(1)
        }

        private fun scaleAndRoundForWidget(source: Bitmap, targetPx: Int, radiusPx: Float): Bitmap {
            val side = minOf(source.width, source.height).coerceAtLeast(1)
            val cropX = (source.width - side) / 2
            val cropY = (source.height - side) / 2
            val output = Bitmap.createBitmap(targetPx, targetPx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val dstRect = RectF(0f, 0f, targetPx.toFloat(), targetPx.toFloat())
            canvas.drawRoundRect(dstRect, radiusPx, radiusPx, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            val srcRect = Rect(cropX, cropY, cropX + side, cropY + side)
            canvas.drawBitmap(source, srcRect, dstRect, paint)
            if (source != output) {
                source.recycle()
            }
            return output
        }
    }
}
