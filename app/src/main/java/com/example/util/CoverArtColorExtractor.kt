package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import coil.Coil
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

data class AmbientGlowPalette(
    val primary: Color,
    val secondary: Color,
    val accent: Color
)

/**
 * Extracts 2-3 dominant vibrant colors from a track's cover image using a fast offscreen 32x32 bitmap,
 * ignoring near-black and near-white pixels so ambient glows stay rich and saturated.
 *
 * If artwork is missing or cannot be read, deterministically generates a rich 2-color palette
 * hashed from the song title so every track gets a unique dynamic color theme.
 */
object CoverArtColorExtractor {

    private val paletteCache = ConcurrentHashMap<String, AmbientGlowPalette>()

    private val FALLBACK_PALETTES = listOf(
        AmbientGlowPalette(Color(0xFF9333EA), Color(0xFFEC4899), Color(0xFFC084FC)), // Violet Rose
        AmbientGlowPalette(Color(0xFF2563EB), Color(0xFF06B6D4), Color(0xFF60A5FA)), // Electric Ocean
        AmbientGlowPalette(Color(0xFFE11D48), Color(0xFFF97316), Color(0xFFFB7185)), // Crimson Sunset
        AmbientGlowPalette(Color(0xFF059669), Color(0xFF14B8A6), Color(0xFF34D399)), // Emerald Pulse
        AmbientGlowPalette(Color(0xFF7C3AED), Color(0xFF3B82F6), Color(0xFFA78BFA)), // Midnight Indigo
        AmbientGlowPalette(Color(0xFFD946EF), Color(0xFF8B5CF6), Color(0xFFF0ABFC)), // Neon Orchid
        AmbientGlowPalette(Color(0xFFEA580C), Color(0xFFEAB308), Color(0xFFFDBA74)), // Amber Flame
        AmbientGlowPalette(Color(0xFF0D9488), Color(0xFF6366F1), Color(0xFF5EEAD4))  // Aurora Teal
    )

    val DefaultPalette = FALLBACK_PALETTES[0]

    fun deterministicFallbackPalette(songTitle: String, artist: String = ""): AmbientGlowPalette {
        val seed = "${songTitle.trim().lowercase()}|${artist.trim().lowercase()}"
        if (seed == "|") return DefaultPalette
        val idx = abs(seed.hashCode()) % FALLBACK_PALETTES.size
        return FALLBACK_PALETTES[idx]
    }

    suspend fun extractPalette(
        context: Context,
        coverUri: String?,
        songTitle: String,
        artist: String = ""
    ): AmbientGlowPalette = withContext(Dispatchers.Default) {
        val cacheKey = "${coverUri.orEmpty()}|${songTitle.trim().lowercase()}"
        paletteCache[cacheKey]?.let { return@withContext it }

        val fallback = deterministicFallbackPalette(songTitle, artist)
        if (coverUri.isNullOrBlank()) {
            paletteCache[cacheKey] = fallback
            return@withContext fallback
        }

        val bitmap = loadSmallBitmap(context, coverUri)
        if (bitmap == null) {
            paletteCache[cacheKey] = fallback
            return@withContext fallback
        }

        val extracted = try {
            extractFromBitmap32x32(bitmap, fallback)
        } catch (_: Exception) {
            fallback
        }

        paletteCache[cacheKey] = extracted
        extracted
    }

    /**
     * Quantizes a 32x32 bitmap into 12 hue buckets (filtering out near-black and near-white pixels)
     * and returns the top 2 distinct vibrant dominant colors plus a brightened accent color.
     */
    fun extractFromBitmap32x32(source: Bitmap, fallback: AmbientGlowPalette = DefaultPalette): AmbientGlowPalette {
        val scaled = if (source.width == 32 && source.height == 32) {
            source
        } else {
            Bitmap.createScaledBitmap(source, 32, 32, true)
        }

        val pixels = IntArray(scaled.width * scaled.height)
        scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
        if (scaled !== source) {
            scaled.recycle()
        }

        return extractFromPixels(pixels, fallback)
    }

    /**
     * Pure pixel-array extractor (also directly unit-testable without native Bitmap allocation).
     */
    fun extractFromPixels(pixels: IntArray, fallback: AmbientGlowPalette = DefaultPalette): AmbientGlowPalette {
        if (pixels.isEmpty()) return fallback

        // 12 hue buckets (30 degrees each) storing weighted R, G, B sums and total vibrancy weight
        val bucketWeight = DoubleArray(12)
        val bucketR = DoubleArray(12)
        val bucketG = DoubleArray(12)
        val bucketB = DoubleArray(12)

        for (argb in pixels) {
            val alpha = (argb ushr 24) and 0xFF
            if (alpha < 128) continue
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF

            val rf = r / 255f
            val gf = g / 255f
            val bf = b / 255f
            val maxC = maxOf(rf, gf, bf)
            val minC = minOf(rf, gf, bf)
            val delta = maxC - minC

            val value = maxC
            val sat = if (maxC == 0f) 0f else delta / maxC

            // Ignore near-black, near-white, and desaturated muddy gray pixels
            if (value < 0.16f) continue
            if (value > 0.94f && sat < 0.16f) continue
            if (sat < 0.18f) continue

            var hue = when {
                delta == 0f -> 0f
                maxC == rf -> 60f * (((gf - bf) / delta) % 6f)
                maxC == gf -> 60f * (((bf - rf) / delta) + 2f)
                else -> 60f * (((rf - gf) / delta) + 4f)
            }
            if (hue < 0f) hue += 360f

            val bucket = ((hue / 30f).toInt()).coerceIn(0, 11)
            // Favor rich mid-bright saturated colors
            val vibrancyWeight = (sat * sat * (0.4 + 0.6 * value)).toDouble()
            bucketWeight[bucket] += vibrancyWeight
            bucketR[bucket] += r * vibrancyWeight
            bucketG[bucket] += g * vibrancyWeight
            bucketB[bucket] += b * vibrancyWeight
        }

        val rankedBuckets = (0 until 12)
            .filter { bucketWeight[it] > 0.0 }
            .sortedByDescending { bucketWeight[it] }

        if (rankedBuckets.isEmpty()) return fallback

        val primaryIdx = rankedBuckets.first()
        val primaryColor = bucketToVibrantColor(bucketR[primaryIdx], bucketG[primaryIdx], bucketB[primaryIdx], bucketWeight[primaryIdx], minBrightness = 0.45f)

        // Pick a second dominant hue bucket at least 2 buckets away for rich gradient contrast
        val secondaryIdx = rankedBuckets.firstOrNull { idx ->
            val dist = minOf(abs(idx - primaryIdx), 12 - abs(idx - primaryIdx))
            dist >= 2
        } ?: rankedBuckets.getOrNull(1)

        val secondaryColor = if (secondaryIdx != null) {
            bucketToVibrantColor(bucketR[secondaryIdx], bucketG[secondaryIdx], bucketB[secondaryIdx], bucketWeight[secondaryIdx], minBrightness = 0.42f)
        } else {
            shiftColorSlightly(primaryColor)
        }

        val accentColor = brightenForAccent(primaryColor)

        return AmbientGlowPalette(
            primary = primaryColor,
            secondary = secondaryColor,
            accent = accentColor
        )
    }

    private fun bucketToVibrantColor(rSum: Double, gSum: Double, bSum: Double, weight: Double, minBrightness: Float): Color {
        val r = (rSum / weight).toInt().coerceIn(0, 255)
        val g = (gSum / weight).toInt().coerceIn(0, 255)
        val b = (bSum / weight).toInt().coerceIn(0, 255)
        val maxVal = maxOf(r, g, b) / 255f
        val scale = if (maxVal in 0.01f..minBrightness) minBrightness / maxVal else 1f
        return Color(
            red = (r * scale).toInt().coerceIn(0, 255),
            green = (g * scale).toInt().coerceIn(0, 255),
            blue = (b * scale).toInt().coerceIn(0, 255)
        )
    }

    private fun brightenForAccent(color: Color): Color {
        return Color(
            red = (color.red * 0.72f + 0.28f).coerceIn(0f, 1f),
            green = (color.green * 0.72f + 0.28f).coerceIn(0f, 1f),
            blue = (color.blue * 0.72f + 0.28f).coerceIn(0f, 1f),
            alpha = 1f
        )
    }

    private fun shiftColorSlightly(color: Color): Color {
        return Color(
            red = (color.red * 0.65f + color.blue * 0.35f).coerceIn(0f, 1f),
            green = (color.green * 0.70f + color.red * 0.20f).coerceIn(0f, 1f),
            blue = (color.blue * 0.75f + 0.25f).coerceIn(0f, 1f),
            alpha = 1f
        )
    }

    private suspend fun loadSmallBitmap(context: Context, coverUri: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            if (!coverUri.startsWith("http://") && !coverUri.startsWith("https://") && !coverUri.startsWith("content://")) {
                val file = File(coverUri.removePrefix("file://"))
                if (file.exists()) {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                    return@withContext BitmapFactory.decodeFile(file.absolutePath, opts)
                }
            }

            val req = ImageRequest.Builder(context)
                .data(coverUri)
                .size(64, 64)
                .allowHardware(false) // Software bitmap required for getPixels()
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .build()

            val result = Coil.imageLoader(context).execute(req)
            if (result is SuccessResult) {
                (result.drawable as? BitmapDrawable)?.bitmap
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}
