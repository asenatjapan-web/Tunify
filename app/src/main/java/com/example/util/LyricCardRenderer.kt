package com.example.util

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.example.service.ListeningStatsSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

enum class LyricCardTheme(val labelAr: String, val labelEn: String, val key: String) {
    AMBIENT_BLUR("توهج الغلاف", "Ambient Cover Blur", "ambient_blur"),
    OBSIDIAN_GOLD("أوبسيديان وذهبي", "Obsidian & Gold", "obsidian_gold"),
    VINYL_MIDNIGHT("فينيل منتصف الليل", "Vinyl Midnight", "vinyl_midnight")
}

/**
 * Native 1080x1920 (9:16 Instagram Story) Canvas Renderer for:
 * 1) Dark Luxury Share Lyric Cards (3 themes + accurate Arabic RTL & English LTR StaticLayout wrapping)
 * 2) Tunify Wrapped Summary Story Cards
 * Includes zero-permission MediaStore PNG saving and FileProvider system sharing.
 */
object LyricCardRenderer {

    private const val STORY_WIDTH = 1080
    private const val STORY_HEIGHT = 1920

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    suspend fun renderLyricCard(
        context: Context,
        title: String,
        artist: String,
        coverUri: String?,
        lyricLines: List<String>,
        theme: LyricCardTheme,
        primaryGlowArgb: Int,
        secondaryGlowArgb: Int,
        accentArgb: Int
    ): Bitmap = withContext(Dispatchers.IO) {
        val coverBmp = loadCoverBitmap(context, coverUri)
        val bitmap = Bitmap.createBitmap(STORY_WIDTH, STORY_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val displayText = lyricLines.filter { it.isNotBlank() }.take(4).joinToString("\n")
        val hasArabic = displayText.any { it in '\u0600'..'\u06FF' } || title.any { it in '\u0600'..'\u06FF' }

        when (theme) {
            LyricCardTheme.AMBIENT_BLUR -> drawAmbientBlurTheme(
                canvas, coverBmp, title, artist, displayText, hasArabic,
                primaryGlowArgb, secondaryGlowArgb, accentArgb
            )
            LyricCardTheme.OBSIDIAN_GOLD -> drawObsidianGoldTheme(
                canvas, coverBmp, title, artist, displayText, hasArabic
            )
            LyricCardTheme.VINYL_MIDNIGHT -> drawVinylMidnightTheme(
                canvas, coverBmp, title, artist, displayText, hasArabic, accentArgb
            )
        }

        // Subtle bottom Tunify watermark
        drawTunifyWatermark(canvas)
        coverBmp?.recycle()
        bitmap
    }

    suspend fun renderWrappedCard(
        context: Context,
        stats: ListeningStatsSnapshot,
        language: AppLanguage
    ): Bitmap = withContext(Dispatchers.IO) {
        val bitmap = Bitmap.createBitmap(STORY_WIDTH, STORY_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val isAr = language == AppLanguage.ARABIC
        val heroCoverUri = stats.topTracks.firstOrNull()?.coverUri
            ?: stats.topArtists.firstOrNull()?.sampleCoverUri
        val heroCoverBmp = loadCoverBitmap(context, heroCoverUri)

        if (heroCoverBmp != null) {
            val blurredHero = fastBoxBlur(heroCoverBmp, 24)
            val src = Rect(0, 0, blurredHero.width, blurredHero.height)
            val dst = Rect(0, 0, STORY_WIDTH, STORY_HEIGHT)
            canvas.drawBitmap(blurredHero, src, dst, Paint(Paint.FILTER_BITMAP_FLAG))
            blurredHero.recycle()
            heroCoverBmp.recycle()

            val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, 0f, STORY_HEIGHT.toFloat(),
                    intArrayOf(0xBF120A28.toInt(), 0xD6090913.toInt(), 0xED06050B.toInt()),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, STORY_WIDTH.toFloat(), STORY_HEIGHT.toFloat(), scrimPaint)
        } else {
            // Deep luxury gradient canvas fallback
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, STORY_WIDTH.toFloat(), STORY_HEIGHT.toFloat(),
                    intArrayOf(0xFF140B2D.toInt(), 0xFF0A0A14.toInt(), 0xFF1A0D2E.toInt()),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, STORY_WIDTH.toFloat(), STORY_HEIGHT.toFloat(), bgPaint)
        }

        // Ambient radial glows
        val glow1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                220f, 340f, 520f,
                intArrayOf(0x668B5CF6, 0x00000000),
                null, Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(220f, 340f, 520f, glow1)

        val glow2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                880f, 1480f, 560f,
                intArrayOf(0x551DB954, 0x00000000),
                null, Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(880f, 1480f, 560f, glow2)

        // Header badge
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF8B5CF6.toInt()
            textSize = 36f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.14f
        }
        canvas.drawText("TUNIFY WRAPPED", STORY_WIDTH / 2f, 175f, badgePaint)

        val headlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 72f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(
            if (isAr) "ملخص استماعك" else "Your Sound Summary",
            STORY_WIDTH / 2f,
            270f,
            headlinePaint
        )

        // 2x2 Summary Stat Cards
        val totalHours = stats.totalListeningSeconds / 3600L
        val totalMins = (stats.totalListeningSeconds % 3600L) / 60L
        val timeValue = if (isAr) {
            if (totalHours > 0) "${totalHours}س ${totalMins}د" else "${totalMins} دقيقة"
        } else {
            if (totalHours > 0) "${totalHours}h ${totalMins}m" else "${totalMins} min"
        }
        val topArtistName = stats.topArtists.firstOrNull()?.let {
            if (isAr) it.displayNameAr else it.displayName
        } ?: if (isAr) "—" else "—"
        val streakText = if (isAr) "${stats.currentStreakDays} يوم" else "${stats.currentStreakDays}d"

        val cards = listOf(
            (if (isAr) "وقت الاستماع" else "Listening Time") to timeValue,
            (if (isAr) "مرات التشغيل" else "Total Plays") to stats.totalPlays.toString(),
            (if (isAr) "فنانك #1" else "#1 Top Artist") to topArtistName,
            (if (isAr) "السلسلة اليومية" else "Daily Streak") to streakText
        )

        val cardW = 450f
        val cardH = 190f
        val startX = 76f
        val gap = 28f
        val startY = 340f

        val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x22FFFFFF }
        val cardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x33FFFFFF
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val statLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFB8B5D0.toInt()
            textSize = 30f
            textAlign = Paint.Align.CENTER
        }
        val statValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 48f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }

        cards.forEachIndexed { idx, (label, value) ->
            val col = idx % 2
            val row = idx / 2
            val left = startX + col * (cardW + gap)
            val top = startY + row * (cardH + gap)
            val rect = RectF(left, top, left + cardW, top + cardH)
            canvas.drawRoundRect(rect, 32f, 32f, cardBgPaint)
            canvas.drawRoundRect(rect, 32f, 32f, cardBorderPaint)
            canvas.drawText(label, rect.centerX(), top + 68f, statLabelPaint)
            val truncatedVal = if (value.length > 14) value.take(13) + "…" else value
            canvas.drawText(truncatedVal, rect.centerX(), top + 138f, statValPaint)
        }

        // Peak Listening Badge Pill
        val peakText = if (isAr) {
            "مزاجك الموسيقي: ${stats.peakBadge.labelAr}"
        } else {
            "Listening Vibe: ${stats.peakBadge.labelEn}"
        }
        val pillRect = RectF(160f, 785f, STORY_WIDTH - 160f, 865f)
        canvas.drawRoundRect(pillRect, 40f, 40f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x338B5CF6 })
        canvas.drawRoundRect(pillRect, 40f, 40f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xAA8B5CF6.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2f
        })
        canvas.drawText(
            peakText,
            pillRect.centerX(),
            pillRect.centerY() + 12f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFE9D5FF.toInt()
                textSize = 34f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
        )

        // Top 5 Tracks Panel
        val panelRect = RectF(76f, 920f, STORY_WIDTH - 76f, 1690f)
        canvas.drawRoundRect(panelRect, 36f, 36f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1CFFFFFF })
        canvas.drawRoundRect(panelRect, 36f, 36f, cardBorderPaint)

        val secHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 40f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = if (isAr) Paint.Align.RIGHT else Paint.Align.LEFT
        }
        canvas.drawText(
            if (isAr) "أكثر 5 أغانٍ استماعاً" else "Top 5 Tracks",
            if (isAr) panelRect.right - 48f else panelRect.left + 48f,
            panelRect.top + 78f,
            secHeaderPaint
        )

        val rankPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFA78BFA.toInt()
            textSize = 42f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val trackTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val trackArtistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF94A3B8.toInt()
            textSize = 26f
        }

        val topTracks = stats.topTracks.take(5)
        topTracks.forEachIndexed { idx, track ->
            val rowTop = panelRect.top + 122f + idx * 124f
            val coverBmp = loadCoverBitmap(context, track.coverUri)
            val artSize = 86f
            val artLeft = panelRect.left + 110f
            val artRect = RectF(artLeft, rowTop, artLeft + artSize, rowTop + artSize)

            canvas.drawText("${idx + 1}", panelRect.left + 48f, rowTop + 56f, rankPaint)

            if (coverBmp != null) {
                drawRoundedBitmap(canvas, coverBmp, artRect, 18f)
                coverBmp.recycle()
            } else {
                canvas.drawRoundRect(artRect, 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2E1065.toInt() })
            }

            val textX = artRect.right + 28f
            val maxChars = 24
            val cleanT = if (track.title.length > maxChars) track.title.take(maxChars - 1) + "…" else track.title
            val cleanA = "${track.artistDisplay} • ${track.plays}x"
            canvas.drawText(cleanT, textX, rowTop + 38f, trackTitlePaint)
            canvas.drawText(cleanA, textX, rowTop + 74f, trackArtistPaint)
        }

        drawTunifyWatermark(canvas)
        bitmap
    }

    private fun drawAmbientBlurTheme(
        canvas: Canvas,
        coverBmp: Bitmap?,
        title: String,
        artist: String,
        lyricsText: String,
        isRtl: Boolean,
        primaryGlowArgb: Int,
        secondaryGlowArgb: Int,
        accentArgb: Int
    ) {
        // Blurred cover backdrop or rich ambient gradient
        if (coverBmp != null) {
            val blurred = fastBoxBlur(coverBmp, 24)
            val src = Rect(0, 0, blurred.width, blurred.height)
            val dst = Rect(0, 0, STORY_WIDTH, STORY_HEIGHT)
            canvas.drawBitmap(blurred, src, dst, Paint(Paint.FILTER_BITMAP_FLAG))
            blurred.recycle()
            // Dark atmospheric vignette overlay
            val scrim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, 0f, STORY_HEIGHT.toFloat(),
                    intArrayOf(0xAA0A0A12.toInt(), 0xCC0B0B14.toInt(), 0xEE08080F.toInt()),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, STORY_WIDTH.toFloat(), STORY_HEIGHT.toFloat(), scrim)
        } else {
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, 0f, STORY_HEIGHT.toFloat(),
                    intArrayOf(primaryGlowArgb, secondaryGlowArgb, 0xFF0A0912.toInt()),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, STORY_WIDTH.toFloat(), STORY_HEIGHT.toFloat(), bg)
        }

        // Frosted Dark Glass Lyric Card
        val cardRect = RectF(92f, 340f, STORY_WIDTH - 92f, 1520f)
        canvas.drawRoundRect(cardRect, 48f, 48f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC13131F.toInt() })
        canvas.drawRoundRect(cardRect, 48f, 48f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x44FFFFFF
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        })

        // Header: Crisp Album Art + Title + Artist
        val artRect = RectF(cardRect.left + 54f, cardRect.top + 56f, cardRect.left + 214f, cardRect.top + 216f)
        if (coverBmp != null) {
            drawRoundedBitmap(canvas, coverBmp, artRect, 26f)
        } else {
            canvas.drawRoundRect(artRect, 26f, 26f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = primaryGlowArgb })
        }

        drawTrackHeaderText(
            canvas, title, artist,
            x = artRect.right + 34f,
            yTitle = artRect.top + 74f,
            yArtist = artRect.top + 130f,
            maxWidth = (cardRect.right - 54f - (artRect.right + 34f)).toInt(),
            titleColor = Color.WHITE,
            artistColor = 0xFFCBD5E1.toInt()
        )

        // Subtle divider accent
        canvas.drawRoundRect(
            RectF(cardRect.left + 54f, artRect.bottom + 46f, cardRect.left + 174f, artRect.bottom + 54f),
            4f, 4f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentArgb }
        )

        // Multi-line wrapped lyrics
        drawWrappedLyrics(
            canvas = canvas,
            text = lyricsText,
            left = cardRect.left + 56f,
            top = artRect.bottom + 110f,
            width = (cardRect.width() - 112f).toInt(),
            textColor = Color.WHITE,
            textSizePx = 62f,
            isRtl = isRtl
        )
    }

    private fun drawObsidianGoldTheme(
        canvas: Canvas,
        coverBmp: Bitmap?,
        title: String,
        artist: String,
        lyricsText: String,
        isRtl: Boolean
    ) {
        // Matte Obsidian background
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, STORY_WIDTH.toFloat(), STORY_HEIGHT.toFloat(),
                intArrayOf(0xFF0A0A0D.toInt(), 0xFF141218.toInt(), 0xFF070709.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, STORY_WIDTH.toFloat(), STORY_HEIGHT.toFloat(), bg)

        // Editorial luxury frame
        val frameRect = RectF(86f, 280f, STORY_WIDTH - 86f, 1580f)
        canvas.drawRoundRect(frameRect, 36f, 36f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF121116.toInt() })
        canvas.drawRoundRect(frameRect, 36f, 36f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x66D4AF37
            style = Paint.Style.STROKE
            strokeWidth = 3f
        })

        // Gold/Crimson vertical editorial accent bar
        val barX = if (isRtl) frameRect.right - 72f else frameRect.left + 58f
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                barX, frameRect.top + 360f, barX, frameRect.bottom - 180f,
                intArrayOf(0xFFD4AF37.toInt(), 0xFFDC2626.toInt()),
                null, Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(
            RectF(barX, frameRect.top + 360f, barX + 12f, frameRect.bottom - 200f),
            6f, 6f, barPaint
        )

        // Cover art + header
        val artRect = RectF(frameRect.left + 56f, frameRect.top + 64f, frameRect.left + 216f, frameRect.top + 224f)
        if (coverBmp != null) {
            drawRoundedBitmap(canvas, coverBmp, artRect, 20f)
        } else {
            canvas.drawRoundRect(artRect, 20f, 20f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF27211B.toInt() })
        }

        drawTrackHeaderText(
            canvas, title, artist,
            x = artRect.right + 34f,
            yTitle = artRect.top + 74f,
            yArtist = artRect.top + 132f,
            maxWidth = (frameRect.right - 56f - (artRect.right + 34f)).toInt(),
            titleColor = 0xFFFDF6E3.toInt(),
            artistColor = 0xFFD4AF37.toInt()
        )

        val lyricsLeft = if (isRtl) frameRect.left + 64f else frameRect.left + 104f
        val lyricsWidth = (frameRect.width() - 196f).toInt()

        drawWrappedLyrics(
            canvas = canvas,
            text = lyricsText,
            left = lyricsLeft,
            top = frameRect.top + 365f,
            width = lyricsWidth,
            textColor = 0xFFF8FAFC.toInt(),
            textSizePx = 60f,
            isRtl = isRtl
        )
    }

    private fun drawVinylMidnightTheme(
        canvas: Canvas,
        coverBmp: Bitmap?,
        title: String,
        artist: String,
        lyricsText: String,
        isRtl: Boolean,
        accentArgb: Int
    ) {
        // Deep midnight navy gradient
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, STORY_HEIGHT.toFloat(),
                intArrayOf(0xFF0A1432.toInt(), 0xFF070C1F.toInt(), 0xFF040611.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, STORY_WIDTH.toFloat(), STORY_HEIGHT.toFloat(), bg)

        // Subtle spotlight behind vinyl
        canvas.drawCircle(
            540f, 520f, 440f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    540f, 520f, 440f,
                    intArrayOf(0x4438BDF8, 0x00000000),
                    null, Shader.TileMode.CLAMP
                )
            }
        )

        // Vinyl record peeking out to the right behind the album cover
        val vinylCx = 665f
        val vinylCy = 520f
        val vinylRadius = 215f
        canvas.drawCircle(vinylCx, vinylCy, vinylRadius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0B0D14.toInt() })
        val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x26FFFFFF
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        for (r in listOf(190f, 165f, 140f, 115f)) {
            canvas.drawCircle(vinylCx, vinylCy, r, groovePaint)
        }
        canvas.drawCircle(vinylCx, vinylCy, 62f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentArgb })
        canvas.drawCircle(vinylCx, vinylCy, 16f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0B0D14.toInt() })

        // Album Cover square overlapping vinyl
        val coverRect = RectF(220f, 300f, 660f, 740f)
        canvas.drawRoundRect(
            RectF(coverRect.left + 8f, coverRect.top + 16f, coverRect.right + 8f, coverRect.bottom + 16f),
            28f, 28f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x88000000.toInt() }
        )
        if (coverBmp != null) {
            drawRoundedBitmap(canvas, coverBmp, coverRect, 28f)
        } else {
            canvas.drawRoundRect(coverRect, 28f, 28f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1E293B.toInt() })
        }

        // Centered Track Title & Artist
        val centerTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 48f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val centerArtist = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF93C5FD.toInt()
            textSize = 34f
            textAlign = Paint.Align.CENTER
        }
        val truncTitle = if (title.length > 28) title.take(27) + "…" else title
        val truncArtist = if (artist.length > 32) artist.take(31) + "…" else artist
        canvas.drawText(truncTitle, STORY_WIDTH / 2f, 835f, centerTitle)
        canvas.drawText(truncArtist, STORY_WIDTH / 2f, 892f, centerArtist)

        // Lyrics block
        drawWrappedLyrics(
            canvas = canvas,
            text = lyricsText,
            left = 108f,
            top = 985f,
            width = STORY_WIDTH - 216,
            textColor = 0xFFF1F5F9.toInt(),
            textSizePx = 58f,
            isRtl = isRtl,
            centered = true
        )
    }

    private fun drawTrackHeaderText(
        canvas: Canvas,
        title: String,
        artist: String,
        x: Float,
        yTitle: Float,
        yArtist: Float,
        maxWidth: Int,
        titleColor: Int,
        artistColor: Int
    ) {
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = titleColor
            textSize = 42f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = artistColor
            textSize = 32f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        val safeTitle = ellipsizeToWidth(title, titlePaint, maxWidth.toFloat())
        val safeArtist = ellipsizeToWidth(artist, artistPaint, maxWidth.toFloat())
        canvas.drawText(safeTitle, x, yTitle, titlePaint)
        canvas.drawText(safeArtist, x, yArtist, artistPaint)
    }

    private fun drawWrappedLyrics(
        canvas: Canvas,
        text: String,
        left: Float,
        top: Float,
        width: Int,
        textColor: Int,
        textSizePx: Float,
        isRtl: Boolean,
        centered: Boolean = false
    ) {
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = textSizePx
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val alignment = when {
            centered -> Layout.Alignment.ALIGN_CENTER
            isRtl -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_NORMAL
        }
        val layout = StaticLayout.Builder
            .obtain(text, 0, text.length, tp, width.coerceAtLeast(200))
            .setAlignment(alignment)
            .setLineSpacing(22f, 1.15f)
            .setMaxLines(10)
            .build()

        canvas.save()
        canvas.translate(left, top)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun drawTunifyWatermark(canvas: Canvas) {
        val wmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xAAFFFFFF.toInt()
            textSize = 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.16f
        }
        canvas.drawText("TUNIFY", STORY_WIDTH / 2f, STORY_HEIGHT - 120f, wmPaint)
    }

    private fun drawRoundedBitmap(canvas: Canvas, bitmap: Bitmap, dst: RectF, radius: Float) {
        val path = Path().apply { addRoundRect(dst, radius, radius, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(path)
        // Center-crop source rect
        val bw = bitmap.width
        val bh = bitmap.height
        val side = minOf(bw, bh)
        val left = (bw - side) / 2
        val top = (bh - side) / 2
        val src = Rect(left, top, left + side, top + side)
        canvas.drawBitmap(bitmap, src, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        canvas.restore()
    }

    private fun ellipsizeToWidth(text: String, paint: TextPaint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "…"
    }

    private fun fastBoxBlur(source: Bitmap, radius: Int): Bitmap {
        val small = Bitmap.createScaledBitmap(source, 72, 128, true)
        val w = small.width
        val h = small.height
        val pix = IntArray(w * h)
        small.getPixels(pix, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        val r = radius.coerceIn(2, 12)

        for (pass in 0 until 2) {
            val src = if (pass == 0) pix else out.copyOf()
            for (y in 0 until h) {
                for (x in 0 until w) {
                    var sr = 0
                    var sg = 0
                    var sb = 0
                    var count = 0
                    for (dy in -r..r step 2) {
                        val ny = (y + dy).coerceIn(0, h - 1)
                        for (dx in -r..r step 2) {
                            val nx = (x + dx).coerceIn(0, w - 1)
                            val c = src[ny * w + nx]
                            sr += Color.red(c)
                            sg += Color.green(c)
                            sb += Color.blue(c)
                            count++
                        }
                    }
                    out[y * w + x] = Color.rgb(sr / count, sg / count, sb / count)
                }
            }
        }
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(out, 0, w, 0, 0, w, h)
        small.recycle()
        return result
    }

    private fun loadCoverBitmap(context: Context, coverUri: String?): Bitmap? {
        if (coverUri.isNullOrBlank()) return null
        return try {
            when {
                coverUri.startsWith("http://") || coverUri.startsWith("https://") -> {
                    val req = Request.Builder().url(coverUri).build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return null
                        val bytes = resp.body?.bytes() ?: return null
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }
                }
                coverUri.startsWith("content://") -> {
                    context.contentResolver.openInputStream(Uri.parse(coverUri))?.use {
                        BitmapFactory.decodeStream(it)
                    }
                }
                else -> {
                    val f = File(coverUri.removePrefix("file://"))
                    if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Saves the rendered 1080x1920 PNG directly to the user's Pictures/Tunify gallery via MediaStore.
     */
    suspend fun savePngToGallery(
        context: Context,
        bitmap: Bitmap,
        fileNamePrefix: String
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val fileName = "${fileNamePrefix}_${System.currentTimeMillis()}.png"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Tunify")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext Result.failure(Exception("Could not create MediaStore entry"))
                resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                Result.success(fileName)
            } else {
                val dir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_PICTURES),
                    "Tunify"
                ).apply { if (!exists()) mkdirs() }
                val outFile = File(dir, fileName)
                FileOutputStream(outFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                Result.success(outFile.absolutePath)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Writes the rendered PNG to cacheDir/shared_cards/ and opens Android's native Share Sheet.
     */
    suspend fun sharePng(
        context: Context,
        bitmap: Bitmap,
        fileNamePrefix: String,
        shareChooserTitle: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val sharedDir = File(context.cacheDir, "shared_cards").apply { if (!exists()) mkdirs() }
            val file = File(sharedDir, "${fileNamePrefix}_${System.currentTimeMillis()}.png")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, shareChooserTitle).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
