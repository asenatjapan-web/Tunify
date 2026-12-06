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
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import coil.Coil
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.stats.ListeningStatsSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream


/**
 * Renders crisp 1080x1920 (9:16 Instagram Story) PNG cards natively on Android Canvas
 * with proper Arabic RTL & English LTR text shaping/wrapping via StaticLayout.
 */
object StoryCardRenderer {
    const val STORY_WIDTH = 1080
    const val STORY_HEIGHT = 1920

    suspend fun loadCoverBitmap(context: Context, coverUri: String?): Bitmap? = withContext(Dispatchers.IO) {
        if (coverUri.isNullOrBlank()) return@withContext null
        try {
            if (!coverUri.startsWith("http://", true) && !coverUri.startsWith("https://", true) && !coverUri.startsWith("content://")) {
                val file = File(coverUri.removePrefix("file://"))
                if (file.exists()) {
                    BitmapFactory.decodeFile(file.absolutePath)?.let { return@withContext it }
                }
            }
            val request = ImageRequest.Builder(context)
                .data(coverUri)
                .size(640, 640)
                .allowHardware(false)
                .build()
            val result = Coil.imageLoader(context).execute(request)
            (result as? SuccessResult)?.drawable?.let { (it as? BitmapDrawable)?.bitmap }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Renders a 1080x1920 Instagram-Ready Lyric Story Card in one of the 3 Dark Luxury themes.
     */
    fun renderLyricStoryBitmap(
        lyricText: String,
        songTitle: String,
        artistName: String,
        theme: LyricCardTheme,
        coverBitmap: Bitmap?,
        accentPrimary: Int = Color.parseColor("#8B5CF6"),
        accentSecondary: Int = Color.parseColor("#EC4899")
    ): Bitmap {
        val bmp = Bitmap.createBitmap(STORY_WIDTH, STORY_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val w = STORY_WIDTH.toFloat()
        val h = STORY_HEIGHT.toFloat()

        when (theme) {
            LyricCardTheme.AMBIENT_BLUR -> {
                // 1. Full-bleed blurred cover art background (fast downscale->upscale box blur)
                if (coverBitmap != null) {
                    val tiny = Bitmap.createScaledBitmap(coverBitmap, 28, 28, true)
                    val blurred = Bitmap.createScaledBitmap(tiny, STORY_WIDTH, STORY_HEIGHT, true)
                    tiny.recycle()
                    canvas.drawBitmap(blurred, 0f, 0f, paint)
                    blurred.recycle()
                    // Dark translucent scrim
                    paint.shader = LinearGradient(
                        0f, 0f, 0f, h,
                        intArrayOf(Color.argb(150, 10, 8, 18), Color.argb(215, 10, 8, 18), Color.argb(242, 8, 6, 14)),
                        floatArrayOf(0f, 0.55f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(0f, 0f, w, h, paint)
                    paint.shader = null
                } else {
                    paint.shader = LinearGradient(
                        0f, 0f, w, h,
                        intArrayOf(darkenColor(accentPrimary, 0.45f), Color.parseColor("#110D1B"), Color.parseColor("#08060E")),
                        floatArrayOf(0f, 0.55f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(0f, 0f, w, h, paint)
                    paint.shader = null
                }

                // Soft ambient radial glow
                paint.shader = RadialGradient(
                    w * 0.5f, h * 0.36f, w * 0.65f,
                    Color.argb(110, Color.red(accentPrimary), Color.green(accentPrimary), Color.blue(accentPrimary)),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, paint)
                paint.shader = null

                // Frosted dark glass card container
                val cardRect = RectF(84f, 340f, w - 84f, h - 320f)
                paint.color = Color.argb(165, 18, 15, 30)
                canvas.drawRoundRect(cardRect, 56f, 56f, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 3f
                paint.color = Color.argb(95, 255, 255, 255)
                canvas.drawRoundRect(cardRect, 56f, 56f, paint)
                paint.style = Paint.Style.FILL

                // Crisp square album thumbnail inside card header
                val thumbRect = RectF(146f, 410f, 326f, 590f)
                drawRoundedCover(canvas, coverBitmap, thumbRect, 28f, accentPrimary, accentSecondary)

                // Song Title & Artist beside thumbnail
                drawMetaText(canvas, songTitle, artistName, 360f, 442f, (w - 146f - 360f).toInt(), Color.WHITE, Color.argb(200, 226, 224, 240))

                // Glowing accent divider
                paint.shader = LinearGradient(146f, 646f, w - 146f, 646f, accentPrimary, accentSecondary, Shader.TileMode.CLAMP)
                canvas.drawRoundRect(RectF(146f, 644f, w - 146f, 650f), 3f, 3f, paint)
                paint.shader = null

                // Main Lyric Block
                drawWrappedLyrics(
                    canvas = canvas,
                    lyricText = lyricText,
                    left = 146f,
                    top = 720f,
                    maxWidth = (w - 292f).toInt(),
                    textColor = Color.WHITE,
                    textSizePx = 62f
                )
            }

            LyricCardTheme.OBSIDIAN_GOLD -> {
                // Matte deep obsidian background
                canvas.drawColor(Color.parseColor("#0A090D"))

                // Subtle royal gold corner glow
                paint.shader = RadialGradient(
                    w * 0.85f, h * 0.16f, w * 0.72f,
                    Color.argb(58, 245, 196, 81),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, paint)
                paint.shader = null

                // Editorial matte frame
                val frameRect = RectF(78f, 290f, w - 78f, h - 290f)
                paint.color = Color.parseColor("#131118")
                canvas.drawRoundRect(frameRect, 44f, 44f, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.5f
                paint.color = Color.argb(90, 245, 196, 81)
                canvas.drawRoundRect(frameRect, 44f, 44f, paint)
                paint.style = Paint.Style.FILL

                // Royal gold -> crimson vertical accent bar
                paint.shader = LinearGradient(
                    136f, 390f, 136f, 1180f,
                    Color.parseColor("#F5C451"),
                    Color.parseColor("#E11D48"),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(RectF(136f, 390f, 150f, 1180f), 7f, 7f, paint)
                paint.shader = null

                // Editorial quote mark
                val quotePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#F5C451")
                    textSize = 150f
                    typeface = Typeface.SERIF
                }
                canvas.drawText("“", 184f, 515f, quotePaint)

                // Bold editorial lyrics
                drawWrappedLyrics(
                    canvas = canvas,
                    lyricText = lyricText,
                    left = 190f,
                    top = 560f,
                    maxWidth = (w - 310f).toInt(),
                    textColor = Color.parseColor("#FAF6EE"),
                    textSizePx = 64f
                )

                // Bottom cover & metadata row
                val thumbRect = RectF(136f, h - 550f, 296f, h - 390f)
                drawRoundedCover(canvas, coverBitmap, thumbRect, 22f, Color.parseColor("#F5C451"), Color.parseColor("#E11D48"))
                drawMetaText(canvas, songTitle, artistName, 330f, h - 515f, (w - 136f - 330f).toInt(), Color.parseColor("#F5C451"), Color.parseColor("#D6D3D1"))
            }

            LyricCardTheme.VINYL_MIDNIGHT -> {
                // Deep midnight navy gradient
                paint.shader = LinearGradient(
                    0f, 0f, w, h,
                    intArrayOf(Color.parseColor("#080D1B"), Color.parseColor("#16193B"), Color.parseColor("#0A0D1C")),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, paint)
                paint.shader = null

                // Subtle neon indigo/cyan halo
                paint.shader = RadialGradient(
                    w * 0.56f, 560f, 440f,
                    Color.argb(90, 56, 189, 248),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, paint)
                paint.shader = null

                // Peeking Vinyl Record behind square cover art
                val vinylCx = 680f
                val vinylCy = 550f
                val vinylRadius = 215f
                paint.color = Color.parseColor("#0C0D12")
                canvas.drawCircle(vinylCx, vinylCy, vinylRadius, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.5f
                for (r in listOf(195f, 170f, 145f, 120f)) {
                    paint.color = Color.argb(42, 255, 255, 255)
                    canvas.drawCircle(vinylCx, vinylCy, r, paint)
                }
                paint.style = Paint.Style.FILL
                paint.color = accentPrimary
                canvas.drawCircle(vinylCx, vinylCy, 64f, paint)
                paint.color = Color.parseColor("#0C0D12")
                canvas.drawCircle(vinylCx, vinylCy, 18f, paint)

                // Square album cover sleeve overlapping left side of vinyl
                val coverRect = RectF(190f, 330f, 630f, 770f)
                drawRoundedCover(canvas, coverBitmap, coverRect, 34f, accentPrimary, accentSecondary)

                // Song title & artist centered below vinyl artwork
                drawCenteredMetaText(canvas, songTitle, artistName, 830f, Color.WHITE, Color.parseColor("#93C5FD"))

                // Frosted lyric panel
                val lyricBox = RectF(88f, 980f, w - 88f, h - 300f)
                paint.color = Color.argb(135, 15, 23, 42)
                canvas.drawRoundRect(lyricBox, 44f, 44f, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2f
                paint.color = Color.argb(70, 147, 197, 253)
                canvas.drawRoundRect(lyricBox, 44f, 44f, paint)
                paint.style = Paint.Style.FILL

                drawWrappedLyrics(
                    canvas = canvas,
                    lyricText = lyricText,
                    left = 140f,
                    top = 1045f,
                    maxWidth = (w - 280f).toInt(),
                    textColor = Color.WHITE,
                    textSizePx = 58f
                )
            }
        }

        // Subtle Tunify watermark footer
        drawTunifyWatermark(canvas, w, h)
        return bmp
    }

    /**
     * Renders a crisp 1080x1920 "Tunify Wrapped" social share summary card.
     */
    fun renderWrappedStoryBitmap(
        stats: ListeningStatsSnapshot,
        isArabic: Boolean,
        topCoverBitmap: Bitmap?
    ): Bitmap {
        val bmp = Bitmap.createBitmap(STORY_WIDTH, STORY_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val w = STORY_WIDTH.toFloat()
        val h = STORY_HEIGHT.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Rich dark high-contrast gradient background
        paint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(Color.parseColor("#1D0B38"), Color.parseColor("#0D0A18"), Color.parseColor("#08070E")),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        // Decorative glowing spheres
        paint.shader = RadialGradient(w * 0.2f, h * 0.14f, 480f, Color.argb(120, 147, 51, 234), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = RadialGradient(w * 0.85f, h * 0.78f, 520f, Color.argb(100, 236, 72, 153), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        // Header
        val titleText = if (isArabic) "ملخص تونيفاي الموسيقي" else "TUNIFY WRAPPED"
        val peakText = if (isArabic) stats.peakBucket.labelAr else stats.peakBucket.labelEn
        drawCenteredHeader(canvas, titleText, peakText, 140f)

        // Highlight Stat Cards (2x2)
        val timeValue = if (stats.hoursPart > 0) "${stats.hoursPart}h ${stats.minutesPart}m" else "${stats.minutesPart}m"
        val streakValue = if (isArabic) "${stats.currentStreakDays} يوم" else "${stats.currentStreakDays}d"
        val topArtistValue = stats.topArtistName ?: (if (isArabic) "لا يوجد بعد" else "None yet")

        val cards = listOf(
            Triple(if (isArabic) "وقت الاستماع" else "LISTENING TIME", timeValue, Color.parseColor("#A855F7")),
            Triple(if (isArabic) "أغاني مشغّلة" else "TRACKS PLAYED", stats.totalTracksPlayed.toString(), Color.parseColor("#EC4899")),
            Triple(if (isArabic) "فنانك #1" else "#1 TOP ARTIST", topArtistValue, Color.parseColor("#38BDF8")),
            Triple(if (isArabic) "سلسلة الأيام" else "DAILY STREAK", streakValue, Color.parseColor("#F59E0B"))
        )

        val cardW = 436f
        val cardH = 210f
        val gap = 36f
        val startX = (w - (cardW * 2 + gap)) / 2f
        val startY = 390f

        cards.forEachIndexed { idx, (label, value, color) ->
            val col = idx % 2
            val row = idx / 2
            val cx = startX + col * (cardW + gap)
            val cy = startY + row * (cardH + gap)
            val rect = RectF(cx, cy, cx + cardW, cy + cardH)

            paint.color = Color.argb(190, 22, 18, 36)
            canvas.drawRoundRect(rect, 34f, 34f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.5f
            paint.color = Color.argb(120, Color.red(color), Color.green(color), Color.blue(color))
            canvas.drawRoundRect(rect, 34f, 34f, paint)
            paint.style = Paint.Style.FILL

            val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = Color.argb(200, 203, 213, 225)
                textSize = 30f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val valPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                textSize = if (value.length > 12) 38f else 54f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            canvas.drawText(label, cx + 32f, cy + 68f, labelPaint)
            canvas.drawText(value.take(16), cx + 32f, cy + 150f, valPaint)
        }

        // Top 5 Tracks Panel
        val listTop = 890f
        val panelRect = RectF(86f, listTop, w - 86f, h - 250f)
        paint.color = Color.argb(185, 19, 16, 32)
        canvas.drawRoundRect(panelRect, 44f, 44f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = Color.argb(65, 255, 255, 255)
        canvas.drawRoundRect(panelRect, 44f, 44f, paint)
        paint.style = Paint.Style.FILL

        val sectionPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 42f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val topHeader = if (isArabic) "أكثر 5 أغانٍ استماعاً" else "TOP 5 TRACKS"
        canvas.drawText(topHeader, 134f, listTop + 82f, sectionPaint)

        // Optional #1 cover thumbnail in top-right of panel
        if (topCoverBitmap != null) {
            drawRoundedCover(canvas, topCoverBitmap, RectF(w - 234f, listTop + 28f, w - 126f, listTop + 136f), 20f, Color.parseColor("#A855F7"), Color.parseColor("#EC4899"))
        }

        val rankPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#C084FC")
            textSize = 40f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val songPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 36f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 28f
        }

        val tracks = stats.topTracks.take(5)
        if (tracks.isEmpty()) {
            val emptyMsg = if (isArabic) "استمع لموسيقاك لتظهر إحصائياتك هنا!" else "Play your favorite tracks to build your Wrapped!"
            canvas.drawText(emptyMsg, 134f, listTop + 220f, subPaint)
        } else {
            tracks.forEachIndexed { i, track ->
                val y = listTop + 190f + i * 116f
                canvas.drawText("#${i + 1}", 134f, y, rankPaint)
                canvas.drawText(track.title.take(28), 220f, y - 8f, songPaint)
                val playLabel = if (isArabic) "${track.artist.take(24)} • ${track.playCount} تشغيل" else "${track.artist.take(24)} • ${track.playCount} plays"
                canvas.drawText(playLabel, 220f, y + 32f, subPaint)
            }
        }

        drawTunifyWatermark(canvas, w, h)
        return bmp
    }

    /**
     * Saves a rendered Story PNG to the device's Pictures/Tunify gallery via MediaStore (zero permissions on API 29+).
     */
    suspend fun saveBitmapToGallery(
        context: Context,
        bitmap: Bitmap,
        fileNamePrefix: String = "tunify_story"
    ): Result<String> = withContext(Dispatchers.IO) {
        val fileName = "${fileNamePrefix}_${System.currentTimeMillis()}.png"
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Tunify")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext Result.failure(IllegalStateException("Could not create MediaStore image entry"))
                resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                Result.success(uri.toString())
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Tunify")
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, fileName)
                FileOutputStream(file).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                Result.success(file.absolutePath)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Writes the Story PNG to cache and launches Android's native Share Sheet via FileProvider.
     */
    suspend fun shareBitmapViaSheet(
        context: Context,
        bitmap: Bitmap,
        fileNamePrefix: String = "tunify_story",
        chooserTitle: String = "Share Tunify Story"
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val cacheFolder = File(context.cacheDir, "shared_cards")
            if (!cacheFolder.exists()) cacheFolder.mkdirs()
            val outFile = File(cacheFolder, "${fileNamePrefix}_${System.currentTimeMillis()}.png")
            FileOutputStream(outFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(shareIntent, chooserTitle).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            withContext(Dispatchers.Main) {
                context.startActivity(chooser)
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun drawRoundedCover(
        canvas: Canvas,
        bitmap: Bitmap?,
        rect: RectF,
        radius: Float,
        fallbackStart: Int,
        fallbackEnd: Int
    ) {
        val save = canvas.save()
        val path = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
        canvas.clipPath(path)
        if (bitmap != null) {
            val srcSize = minOf(bitmap.width, bitmap.height)
            val srcLeft = (bitmap.width - srcSize) / 2
            val srcTop = (bitmap.height - srcSize) / 2
            val srcRect = Rect(srcLeft, srcTop, srcLeft + srcSize, srcTop + srcSize)
            canvas.drawBitmap(bitmap, srcRect, rect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        } else {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom, fallbackStart, fallbackEnd, Shader.TileMode.CLAMP)
            }
            canvas.drawRect(rect, p)
        }
        canvas.restoreToCount(save)
    }

    private fun drawMetaText(
        canvas: Canvas,
        title: String,
        artist: String,
        x: Float,
        y: Float,
        maxWidth: Int,
        titleColor: Int,
        artistColor: Int
    ) {
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = titleColor
            textSize = 44f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = artistColor
            textSize = 34f
        }
        val titleLayout = StaticLayout.Builder.obtain(title.take(42), 0, title.take(42).length, titlePaint, maxWidth.coerceAtLeast(100))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(2)
            .build()
        canvas.save()
        canvas.translate(x, y)
        titleLayout.draw(canvas)
        canvas.translate(0f, titleLayout.height + 12f)
        val artistLayout = StaticLayout.Builder.obtain(artist.take(36), 0, artist.take(36).length, artistPaint, maxWidth.coerceAtLeast(100))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(1)
            .build()
        artistLayout.draw(canvas)
        canvas.restore()
    }

    private fun drawCenteredMetaText(
        canvas: Canvas,
        title: String,
        artist: String,
        y: Float,
        titleColor: Int,
        artistColor: Int
    ) {
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = titleColor
            textSize = 46f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = artistColor
            textSize = 34f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(title.take(34), STORY_WIDTH / 2f, y, titlePaint)
        canvas.drawText(artist.take(32), STORY_WIDTH / 2f, y + 54f, artistPaint)
    }

    private fun drawCenteredHeader(canvas: Canvas, title: String, badge: String, y: Float) {
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 62f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(title, STORY_WIDTH / 2f, y, titlePaint)

        val badgePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E9D5FF")
            textSize = 36f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val badgeW = badgePaint.measureText(badge) + 84f
        val pill = RectF(STORY_WIDTH / 2f - badgeW / 2f, y + 48f, STORY_WIDTH / 2f + badgeW / 2f, y + 128f)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 147, 51, 234) }
        canvas.drawRoundRect(pill, 40f, 40f, bgPaint)
        canvas.drawText(badge, STORY_WIDTH / 2f, y + 100f, badgePaint)
    }

    private fun drawWrappedLyrics(
        canvas: Canvas,
        lyricText: String,
        left: Float,
        top: Float,
        maxWidth: Int,
        textColor: Int,
        textSizePx: Float
    ) {
        val clean = lyricText.trim().ifBlank { "♪" }
        val adjustedSize = when {
            clean.length > 180 -> (textSizePx * 0.72f)
            clean.length > 110 -> (textSizePx * 0.84f)
            else -> textSizePx
        }
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = adjustedSize
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val layout = StaticLayout.Builder.obtain(clean, 0, clean.length, textPaint, maxWidth.coerceAtLeast(200))
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(18f, 1.15f)
            .setMaxLines(8)
            .build()

        canvas.save()
        canvas.translate(left, top)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun drawTunifyWatermark(canvas: Canvas, w: Float, h: Float) {
        val wmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(165, 255, 255, 255)
            textSize = 34f
            letterSpacing = 0.14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("TUNIFY", w / 2f, h - 110f, wmPaint)
    }

    private fun darkenColor(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }
}
