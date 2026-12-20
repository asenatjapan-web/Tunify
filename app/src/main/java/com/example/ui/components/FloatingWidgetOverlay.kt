package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Minimize
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AudioFxMode
import com.example.model.PlayerState
import com.example.util.AmbientPalette
import com.example.util.AppLanguage
import com.example.util.ArtistNormalizer
import com.example.util.rememberUpgradeCopy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/**
 * Draggable Floating Glass Mini-Widget overlay pinned across all screens.
 * Supports:
 * - Full compact floating player card (cover art, title, artist, progress bar, Prev, Play/Pause, Next, quick FX toggle)
 * - Collapsing into a glowing spinning Floating Vinyl Bubble that drags anywhere on screen.
 */
@Composable
fun FloatingWidgetOverlay(
    playerState: PlayerState,
    palette: AmbientPalette,
    language: AppLanguage,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onCycleFx: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    onClose: () -> Unit,
    playbackPositionMsFlow: StateFlow<Long>? = null,
    modifier: Modifier = Modifier
) {
    val song = playerState.currentSong ?: return
    val copy = rememberUpgradeCopy(language)
    val displayTitle = remember(song.title) {
        song.title.trim().ifBlank { "Tunify" }
    }
    val displayArtist = remember(song.artist) {
        if (ArtistNormalizer.isUnknownArtist(song.artist)) "" else song.artist.trim()
    }

    var isCollapsedToVinyl by remember { mutableStateOf(false) }

    val density = LocalDensity.current

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val maxW = with(density) { maxWidth.toPx() }
        val maxH = with(density) { maxHeight.toPx() }
        val widgetWidthPx = with(density) { (if (isCollapsedToVinyl) 66.dp else 284.dp).toPx() }
        val widgetHeightPx = with(density) { (if (isCollapsedToVinyl) 66.dp else 132.dp).toPx() }
        val marginPx = with(density) { 14.dp.toPx() }

        var offsetX by remember { mutableFloatStateOf((maxW - widgetWidthPx - marginPx).coerceAtLeast(marginPx)) }
        var offsetY by remember { mutableFloatStateOf((maxH * 0.16f).coerceIn(marginPx, (maxH - widgetHeightPx - marginPx).coerceAtLeast(marginPx))) }

        // Keep widget clamped inside screen when switching between collapsed & expanded
        val clampedX = offsetX.coerceIn(marginPx, (maxW - widgetWidthPx - marginPx).coerceAtLeast(marginPx))
        val clampedY = offsetY.coerceIn(marginPx, (maxH - widgetHeightPx - marginPx).coerceAtLeast(marginPx))

        Box(
            modifier = Modifier
                .offset { IntOffset(clampedX.roundToInt(), clampedY.roundToInt()) }
                .pointerInput(isCollapsedToVinyl, maxW, maxH) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        offsetX = (offsetX + dragAmount.x)
                            .coerceIn(marginPx, (maxW - widgetWidthPx - marginPx).coerceAtLeast(marginPx))
                        offsetY = (offsetY + dragAmount.y)
                            .coerceIn(marginPx, (maxH - widgetHeightPx - marginPx).coerceAtLeast(marginPx))
                    }
                }
        ) {
            if (isCollapsedToVinyl) {
                FloatingVinylBubble(
                    coverUri = song.coverUri,
                    songId = song.id,
                    isPlaying = playerState.isPlaying,
                    accentColor = palette.accentColor,
                    contentDesc = copy.expandWidgetDesc,
                    onClick = { isCollapsedToVinyl = false }
                )
            } else {
                Surface(
                    modifier = Modifier
                        .width(284.dp)
                        .shadow(20.dp, RoundedCornerShape(22.dp))
                        .testTag("floating_glass_widget"),
                    shape = RoundedCornerShape(22.dp),
                    color = Color(0xEE181818),
                    border = BorderStroke(
                        width = 1.dp,
                        color = Color.White.copy(alpha = 0.14f)
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        palette.primaryGlow.copy(alpha = 0.22f),
                                        Color(0xEE181818)
                                    )
                                )
                            )
                    ) {
                        // Top info row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onOpenNowPlaying)
                                .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SongArtwork(
                                coverUri = song.coverUri,
                                songId = song.id,
                                size = 44.dp,
                                shapeRadius = 11.dp
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = displayTitle,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = displayArtist,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.68f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { isCollapsedToVinyl = true },
                                modifier = Modifier
                                    .size(34.dp)
                                    .testTag("floating_widget_collapse_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Minimize,
                                    contentDescription = copy.collapseToVinylDesc,
                                    tint = Color.White.copy(alpha = 0.78f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = onClose,
                                modifier = Modifier
                                    .size(34.dp)
                                    .testTag("floating_widget_close_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = copy.closeWidgetDesc,
                                    tint = Color.White.copy(alpha = 0.78f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        // Transport & Quick FX Row (strictly LTR for media arrows)
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                // Quick FX Pill
                                val fxLabel = when (playerState.fxMode) {
                                    AudioFxMode.NORMAL -> "1.0x"
                                    AudioFxMode.SLOWED_REVERB -> "0.86x"
                                    AudioFxMode.NIGHTCORE -> "1.22x"
                                }
                                Surface(
                                    onClick = onCycleFx,
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (playerState.fxMode != AudioFxMode.NORMAL) {
                                        palette.accentColor.copy(alpha = 0.28f)
                                    } else {
                                        Color.White.copy(alpha = 0.09f)
                                    },
                                    modifier = Modifier.testTag("floating_widget_fx_btn")
                                ) {
                                    Text(
                                        text = fxLabel,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (playerState.fxMode != AudioFxMode.NORMAL) palette.accentColor else Color.White.copy(alpha = 0.85f),
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                    )
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    IconButton(
                                        onClick = onPrevious,
                                        modifier = Modifier
                                            .size(38.dp)
                                            .testTag("floating_widget_prev_btn")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.SkipPrevious,
                                            contentDescription = "Previous",
                                            tint = Color.White,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    Surface(
                                        onClick = onTogglePlayPause,
                                        shape = CircleShape,
                                        color = Color.White,
                                        modifier = Modifier
                                            .size(38.dp)
                                            .testTag("floating_widget_play_pause_btn")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                                contentDescription = if (playerState.isPlaying) "Pause" else "Play",
                                                tint = Color.Black,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = onNext,
                                        modifier = Modifier
                                            .size(38.dp)
                                            .testTag("floating_widget_next_btn")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.SkipNext,
                                            contentDescription = "Next",
                                            tint = Color.White,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        FloatingWidgetProgressBar(
                            durationMs = playerState.durationMs,
                            fallbackPositionMs = playerState.currentPositionMs,
                            playbackPositionMsFlow = playbackPositionMsFlow,
                            accentColor = palette.accentColor
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingWidgetProgressBar(
    durationMs: Long,
    fallbackPositionMs: Long,
    playbackPositionMsFlow: StateFlow<Long>?,
    accentColor: Color
) {
    val livePos = playbackPositionMsFlow?.collectAsStateWithLifecycle()?.value ?: fallbackPositionMs
    val progress = if (durationMs > 0L) {
        (livePos.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    LinearProgressIndicator(
        progress = { progress },
        modifier = Modifier
            .fillMaxWidth()
            .height(3.dp),
        color = accentColor,
        trackColor = Color.White.copy(alpha = 0.12f)
    )
}

@Composable
private fun FloatingVinylBubble(
    coverUri: String?,
    songId: Long,
    isPlaying: Boolean,
    accentColor: Color,
    contentDesc: String,
    onClick: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "vinylSpin")
    val angle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "vinylAngle"
    )

    Box(
        modifier = Modifier
            .size(64.dp)
            .shadow(16.dp, CircleShape, ambientColor = accentColor, spotColor = accentColor)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    listOf(Color(0xFF121212), Color(0xFF181818), accentColor.copy(alpha = 0.45f))
                )
            )
            .clickable(onClick = onClick)
            .testTag("floating_vinyl_bubble"),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(Color(0xFF121212))
                .rotate(if (isPlaying) angle else 0f),
            contentAlignment = Alignment.Center
        ) {
            SongArtwork(
                coverUri = coverUri,
                songId = songId,
                size = 36.dp,
                shapeRadius = 18.dp
            )
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF121212))
            )
        }
    }
}
