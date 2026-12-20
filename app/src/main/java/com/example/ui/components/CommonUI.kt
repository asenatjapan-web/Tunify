package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import java.io.File
import java.util.Locale

fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0) return "0:00"
    val totalSeconds = durationMs / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.getDefault(), "%d:%02d", minutes, seconds)
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.getDefault(), "%.1f GB", gb)
        mb >= 1.0 -> String.format(Locale.getDefault(), "%.1f MB", mb)
        kb >= 1.0 -> String.format(Locale.getDefault(), "%.0f KB", kb)
        else -> "$bytes B"
    }
}

val ArtGradients = listOf(
    listOf(Color(0xFF6366F1), Color(0xFFA855F7)),
    listOf(Color(0xFF8B5CF6), Color(0xFFD946EF)),
    listOf(Color(0xFF3B82F6), Color(0xFF06B6D4)),
    listOf(Color(0xFF10B981), Color(0xFF059669)),
    listOf(Color(0xFFF59E0B), Color(0xFFD97706)),
    listOf(Color(0xFFEC4899), Color(0xFFF43F5E))
)

fun extractYouTubeId(url: String): String? {
    return com.example.download.AudioDownloadManager.extractYouTubeId(url)
}

@Composable
fun SongArtwork(
    coverUri: String?,
    songId: Long,
    size: Dp = 52.dp,
    shapeRadius: Dp = 10.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val sizePx = with(density) { size.roundToPx().coerceAtLeast(48) }
    val shape = remember(shapeRadius) { RoundedCornerShape(shapeRadius) }
    val colorIndex = (songId.toInt() % ArtGradients.size).let { if (it < 0) it + ArtGradients.size else it }
    val gradientBrush = remember(colorIndex) { Brush.linearGradient(ArtGradients[colorIndex]) }

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(gradientBrush),
        contentAlignment = Alignment.Center
    ) {
        val resolvedCover = remember(coverUri) {
            if (coverUri.isNullOrBlank()) {
                null
            } else if (coverUri.startsWith("http://") || coverUri.startsWith("https://") || coverUri.startsWith("content://")) {
                coverUri
            } else if (coverUri.length == 11 && !coverUri.contains("/")) {
                "https://i.ytimg.com/vi/$coverUri/hqdefault.jpg"
            } else if (coverUri.contains("youtube.com") || coverUri.contains("youtu.be")) {
                val ytId = extractYouTubeId(coverUri)
                if (ytId != null) "https://i.ytimg.com/vi/$ytId/hqdefault.jpg" else coverUri
            } else {
                val clean = coverUri.removePrefix("file://")
                if (File(clean).exists()) clean else null
            }
        }

        if (!resolvedCover.isNullOrBlank()) {
            val request = remember(resolvedCover, sizePx) {
                val data: Any = if (resolvedCover.startsWith("http") || resolvedCover.startsWith("content://")) {
                    resolvedCover
                } else {
                    File(resolvedCover)
                }
                ImageRequest.Builder(context)
                    .data(data)
                    .size(sizePx)
                    .memoryCacheKey("${resolvedCover}_$sizePx")
                    .diskCacheKey(resolvedCover)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .allowHardware(true)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = "Album Artwork",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.9f),
                modifier = Modifier.size(size * 0.45f)
            )
        }
    }
}
