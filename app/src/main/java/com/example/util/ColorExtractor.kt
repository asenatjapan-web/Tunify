package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.util.LruCache
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs

data class AmbientPalette(
    val primaryGlow: Color,
    val secondaryGlow: Color,
    val accentColor: Color
)

/**
 * Dynamic Cover-Art Ambient Glow Extractor.
 * Samples cover art down to a 32x32 offscreen Bitmap, ignores near-black and near-white pixels,
 * and returns 2-3 vibrant dominant colors. Falls back cleanly to a deterministic title-hashed
 * luxury 2-color palette whenever cover art is missing or unreachable.
 */
object ColorExtractor {

    private val cache = LruCache<String, AmbientPalette>(80)

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private val fallbackPalettes = listOf(
        AmbientPalette(Color(0xFF7C3AED), Color(0xFF2E1065), Color(0xFFA78BFA)),
        AmbientPalette(Color(0xFFBE185D), Color(0xFF4C0519), Color(0xFFF472B6)),
        AmbientPalette(Color(0xFF0891B2), Color(0xFF083344), Color(0xFF22D3EE)),
        AmbientPalette(Color(0xFF059669), Color(0xFF064E3B), Color(0xFF34D399)),
        AmbientPalette(Color(0xFFD97706), Color(0xFF451A03), Color(0xFFFBBF24)),
        AmbientPalette(Color(0xFFDC2626), Color(0xFF450A0A), Color(0xFFF87171)),
        AmbientPalette(Color(0xFF2563EB), Color(0xFF172554), Color(0xFF60A5FA)),
        AmbientPalette(Color(0xFF9333EA), Color(0xFF3B0764), Color(0xFFC084FC))
    )

    fun deterministicPalette(seed: String): AmbientPalette {
        val idx = abs(seed.hashCode()) % fallbackPalettes.size
        return fallbackPalettes[idx]
    }

    suspend fun extractPalette(
        context: Context,
        coverUri: String?,
        fallbackSeed: String
    ): AmbientPalette {
        val cacheKey = "${coverUri.orEmpty()}|$fallbackSeed"
        cache.get(cacheKey)?.let { return it }

        val extracted = withContext(Dispatchers.IO) {
            try {
                val bmp = decodeSmallBitmap(context, coverUri)
                if (bmp != null) {
                    val palette = quantizeBitmap(bmp)
                    if (!bmp.isRecycled) bmp.recycle()
                    palette
                } else null
            } catch (_: Exception) {
                null
            }
        }

        val finalPalette = extracted ?: deterministicPalette(fallbackSeed)
        cache.put(cacheKey, finalPalette)
        return finalPalette
    }

    private fun decodeSmallBitmap(context: Context, coverUri: String?): Bitmap? {
        if (coverUri.isNullOrBlank()) return null
        return try {
            val rawBitmap = when {
                coverUri.startsWith("http://") || coverUri.startsWith("https://") -> {
                    val req = Request.Builder().url(coverUri).build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return null
                        val bytes = resp.body?.bytes() ?: return null
                        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    }
                }
                coverUri.startsWith("content://") -> {
                    context.contentResolver.openInputStream(Uri.parse(coverUri))?.use { stream ->
                        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                        BitmapFactory.decodeStream(stream, null, opts)
                    }
                }
                else -> {
                    val clean = coverUri.removePrefix("file://")
                    val f = File(clean)
                    if (f.exists()) {
                        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                        BitmapFactory.decodeFile(f.absolutePath, opts)
                    } else null
                }
            } ?: return null

            val scaled = Bitmap.createScaledBitmap(rawBitmap, 32, 32, true)
            if (scaled !== rawBitmap) rawBitmap.recycle()
            scaled
        } catch (_: Exception) {
            null
        }
    }

    private fun quantizeBitmap(bitmap: Bitmap): AmbientPalette? {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        // 12 hue buckets (30 deg each) storing count & weighted RGB sums
        val bucketCount = IntArray(12)
        val bucketWeight = FloatArray(12)
        val bucketR = FloatArray(12)
        val bucketG = FloatArray(12)
        val bucketB = FloatArray(12)
        val hsv = FloatArray(3)

        for (px in pixels) {
            val alpha = AndroidColor.alpha(px)
            if (alpha < 180) continue
            val r = AndroidColor.red(px)
            val g = AndroidColor.green(px)
            val b = AndroidColor.blue(px)
            val luma = 0.299f * r + 0.587f * g + 0.114f * b
            // Ignore near-black and near-white pixels
            if (luma < 22f || luma > 236f) continue

            AndroidColor.RGBToHSV(r, g, b, hsv)
            val sat = hsv[1]
            val value = hsv[2]
            if (sat < 0.12f) continue

            val hueBucket = ((hsv[0] / 30f).toInt()).coerceIn(0, 11)
            val weight = 0.4f + sat * 1.5f + (1f - abs(value - 0.55f)) * 0.6f
            bucketCount[hueBucket]++
            bucketWeight[hueBucket] += weight
            bucketR[hueBucket] += r * weight
            bucketG[hueBucket] += g * weight
            bucketB[hueBucket] += b * weight
        }

        val rankedBuckets = (0 until 12)
            .filter { bucketCount[it] >= 3 }
            .sortedByDescending { bucketWeight[it] }

        if (rankedBuckets.isEmpty()) return null

        val top1 = rankedBuckets[0]
        val w1 = bucketWeight[top1].coerceAtLeast(1f)
        val r1 = (bucketR[top1] / w1).toInt().coerceIn(0, 255)
        val g1 = (bucketG[top1] / w1).toInt().coerceIn(0, 255)
        val b1 = (bucketB[top1] / w1).toInt().coerceIn(0, 255)

        // Pick a second distinct bucket if available, otherwise derive a deeper companion tone
        val top2 = rankedBuckets.drop(1).firstOrNull { bucket ->
            val diff = abs(bucket - top1)
            diff >= 2 && diff <= 10
        }

        val primaryHsv = FloatArray(3)
        AndroidColor.RGBToHSV(r1, g1, b1, primaryHsv)

        // Rich, clearly noticeable atmospheric backdrop glow while preserving text readability
        val glowPrimary = Color(
            AndroidColor.HSVToColor(
                floatArrayOf(
                    primaryHsv[0],
                    primaryHsv[1].coerceIn(0.58f, 0.94f),
                    primaryHsv[2].coerceIn(0.48f, 0.76f)
                )
            )
        )

        val glowSecondary = if (top2 != null) {
            val w2 = bucketWeight[top2].coerceAtLeast(1f)
            val r2 = (bucketR[top2] / w2).toInt().coerceIn(0, 255)
            val g2 = (bucketG[top2] / w2).toInt().coerceIn(0, 255)
            val b2 = (bucketB[top2] / w2).toInt().coerceIn(0, 255)
            val secHsv = FloatArray(3)
            AndroidColor.RGBToHSV(r2, g2, b2, secHsv)
            Color(
                AndroidColor.HSVToColor(
                    floatArrayOf(
                        secHsv[0],
                        secHsv[1].coerceIn(0.45f, 0.86f),
                        secHsv[2].coerceIn(0.28f, 0.52f)
                    )
                )
            )
        } else {
            Color(
                AndroidColor.HSVToColor(
                    floatArrayOf(
                        (primaryHsv[0] + 24f) % 360f,
                        primaryHsv[1].coerceIn(0.48f, 0.82f),
                        0.32f
                    )
                )
            )
        }

        // Bright legible accent for active seek bar & highlights
        val accent = Color(
            AndroidColor.HSVToColor(
                floatArrayOf(
                    primaryHsv[0],
                    primaryHsv[1].coerceIn(0.60f, 0.94f),
                    primaryHsv[2].coerceIn(0.80f, 0.98f)
                )
            )
        )

        return AmbientPalette(
            primaryGlow = glowPrimary,
            secondaryGlow = glowSecondary,
            accentColor = accent
        )
    }
}
