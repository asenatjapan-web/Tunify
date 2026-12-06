package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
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
import com.example.util.AmbientGlowPalette
import com.example.util.appStrings
import kotlin.math.roundToInt

/**
 * Draggable Floating Glass Mini-Widget overlay that stays pinned above all screens.
 * Supports expanding/minimizing into a glowing spinning vinyl bubble, quick Slowed/Normal toggle,
 * playback controls, and optional Android system Picture-in-Picture launch.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FloatingMiniWidget(
    playerState: PlayerState,
    ambientPalette: AmbientGlowPalette,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSelectFxMode: (AudioFxMode) -> Unit,
    onExpandNowPlaying: () -> Unit,
    onEnterSystemPip: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val song = playerState.currentSong ?: return
    val strings = appStrings()

    var isMinimizedBubble by remember { mutableStateOf(false) }

    val glowPrimary by animateColorAsState(
        targetValue = ambientPalette.primary,
        animationSpec = tween(durationMillis = 900),
        label = "floatingGlowPrimary"
    )
    val glowSecondary by animateColorAsState(
        targetValue = ambientPalette.secondary,
        animationSpec = tween(durationMillis = 900),
        label = "floatingGlowSecondary"
    )
    val glowAccent by animateColorAsState(
        targetValue = ambientPalette.accent,
        animationSpec = tween(durationMillis = 900),
        label = "floatingGlowAccent"
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag("floating_mini_widget_layer")
    ) {
        val density = LocalDensity.current
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val maxHeightPx = with(density) { maxHeight.toPx() }
        val widgetWidthPx = with(density) { (if (isMinimizedBubble) 68.dp else 296.dp).toPx() }
        val widgetHeightPx = with(density) { (if (isMinimizedBubble) 68.dp else 146.dp).toPx() }

        var offsetX by remember { mutableFloatStateOf(((maxWidthPx - widgetWidthPx) / 2f).coerceAtLeast(16f)) }
        var offsetY by remember { mutableFloatStateOf((maxHeightPx * 0.14f).coerceAtLeast(48f)) }

        val clampedX = offsetX.coerceIn(12f, (maxWidthPx - widgetWidthPx - 12f).coerceAtLeast(12f))
        val clampedY = offsetY.coerceIn(48f, (maxHeightPx - widgetHeightPx - 96f).coerceAtLeast(48f))

        Box(
            modifier = Modifier
                .offset { IntOffset(clampedX.roundToInt(), clampedY.roundToInt()) }
                .pointerInput(isMinimizedBubble) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        offsetX = (offsetX + dragAmount.x).coerceIn(12f, (maxWidthPx - widgetWidthPx - 12f).coerceAtLeast(12f))
                        offsetY = (offsetY + dragAmount.y).coerceIn(48f, (maxHeightPx - widgetHeightPx - 96f).coerceAtLeast(48f))
                    }
                }
        ) {
            AnimatedContent(
                targetState = isMinimizedBubble,
                label = "floatingWidgetMode"
            ) { minimized ->
                if (minimized) {
                    // Glowing spinning vinyl bubble
                    val infiniteTransition = rememberInfiniteTransition(label = "vinylSpin")
                    val rotation by infiniteTransition.animateFloat(
                        initialValue = 0f,
                        targetValue = 360f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(
                                durationMillis = if (playerState.fxMode == AudioFxMode.SLOWED_REVERB) 9000 else 5500,
                                easing = LinearEasing
                            ),
                            repeatMode = RepeatMode.Restart
                        ),
                        label = "vinylRotation"
                    )

                    Box(
                        modifier = Modifier
                            .size(66.dp)
                            .shadow(18.dp, CircleShape, ambientColor = glowPrimary, spotColor = glowPrimary)
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(glowPrimary.copy(alpha = 0.72f), Color(0xFF121212))
                                )
                            )
                            .border(
                                width = 2.dp,
                                brush = Brush.linearGradient(listOf(glowAccent, glowSecondary)),
                                shape = CircleShape
                            )
                            .clickable { isMinimizedBubble = false }
                            .testTag("floating_widget_vinyl_bubble"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .rotate(if (playerState.isPlaying) rotation else 0f)
                                .clip(CircleShape)
                        ) {
                            SongArtwork(
                                coverUri = song.coverUri ?: song.artworkUrl,
                                songId = song.id.hashCode().toLong(),
                                size = 50.dp,
                                shapeRadius = 25.dp
                            )
                        }
                        // Center vinyl spindle hole
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF121212))
                                .border(1.5.dp, glowAccent, CircleShape)
                        )
                    }
                } else {
                    // Expanded Draggable Floating Glass Widget
                    val effectiveDuration = playerState.durationMs.takeIf { it > 0L }
                        ?: song.durationMs.takeIf { it > 0L }
                        ?: song.duration
                    val progress = if (effectiveDuration > 0L) {
                        (playerState.currentPositionMs.toFloat() / effectiveDuration).coerceIn(0f, 1f)
                    } else 0f

                    val isSlowed = playerState.fxMode == AudioFxMode.SLOWED_REVERB

                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = Color(0xEE181818),
                        shadowElevation = 20.dp,
                        modifier = Modifier
                            .width(296.dp)
                            .border(
                                width = 1.dp,
                                color = Color.White.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(22.dp)
                            )
                            .testTag("floating_widget_card")
                    ) {
                        Box(
                            modifier = Modifier
                                .background(
                                    Brush.radialGradient(
                                        colors = listOf(
                                            glowPrimary.copy(alpha = 0.24f),
                                            Color.Transparent
                                        )
                                    )
                                )
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp)
                            ) {
                                // Top Row: Artwork + Scrolling Title + Quick Actions
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clickable(onClick = onExpandNowPlaying)
                                    ) {
                                        SongArtwork(
                                            coverUri = song.coverUri ?: song.artworkUrl,
                                            songId = song.id.hashCode().toLong(),
                                            size = 46.dp,
                                            shapeRadius = 12.dp
                                        )
                                    }

                                    Spacer(modifier = Modifier.width(10.dp))

                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable(onClick = onExpandNowPlaying)
                                    ) {
                                        Text(
                                            text = song.title.ifBlank { "Tunify" },
                                            style = MaterialTheme.typography.titleSmall.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 14.sp
                                            ),
                                            color = Color.White,
                                            maxLines = 1,
                                            modifier = Modifier.basicMarquee()
                                        )
                                        Text(
                                            text = song.artist.ifBlank { strings.unknownArtist },
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                                            color = Color.White.copy(alpha = 0.72f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    if (onEnterSystemPip != null) {
                                        IconButton(
                                            onClick = onEnterSystemPip,
                                            modifier = Modifier
                                                .size(30.dp)
                                                .testTag("floating_widget_system_pip")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.PictureInPictureAlt,
                                                contentDescription = strings.systemPipBtn,
                                                tint = glowAccent,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }

                                    IconButton(
                                        onClick = { isMinimizedBubble = true },
                                        modifier = Modifier
                                            .size(30.dp)
                                            .testTag("floating_widget_minimize")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Compress,
                                            contentDescription = strings.minimizeWidget,
                                            tint = Color.White.copy(alpha = 0.8f),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }

                                    IconButton(
                                        onClick = onDismiss,
                                        modifier = Modifier
                                            .size(30.dp)
                                            .testTag("floating_widget_close")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = strings.close,
                                            tint = Color.White.copy(alpha = 0.8f),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                // Progress Line
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                        .clip(RoundedCornerShape(2.dp)),
                                    color = glowAccent,
                                    trackColor = Color.White.copy(alpha = 0.16f)
                                )

                                Spacer(modifier = Modifier.height(8.dp))

                                // Bottom Controls Row (Always LTR for transport buttons)
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        // Quick Slowed / Normal pill toggle
                                        Surface(
                                            onClick = {
                                                onSelectFxMode(
                                                    if (isSlowed) AudioFxMode.NORMAL else AudioFxMode.SLOWED_REVERB
                                                )
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (isSlowed) glowPrimary.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.10f),
                                            modifier = Modifier.testTag("floating_widget_fx_toggle")
                                        ) {
                                            Text(
                                                text = if (isSlowed) strings.fxSlowedShort else strings.fxNormal,
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 10.5.sp
                                                ),
                                                color = if (isSlowed) glowAccent else Color.White.copy(alpha = 0.85f),
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                            )
                                        }

                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            IconButton(
                                                onClick = onPrevious,
                                                modifier = Modifier
                                                    .size(34.dp)
                                                    .testTag("floating_widget_prev")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.SkipPrevious,
                                                    contentDescription = strings.nowPlayingPrevious,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }

                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(CircleShape)
                                                    .background(glowPrimary)
                                                    .clickable(onClick = onTogglePlayPause)
                                                    .testTag("floating_widget_play_pause"),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                                    contentDescription = if (playerState.isPlaying) strings.nowPlayingPause else strings.nowPlayingPlay,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }

                                            IconButton(
                                                onClick = onNext,
                                                modifier = Modifier
                                                    .size(34.dp)
                                                    .testTag("floating_widget_next")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.SkipNext,
                                                    contentDescription = strings.nowPlayingNext,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }

                                        IconButton(
                                            onClick = onExpandNowPlaying,
                                            modifier = Modifier
                                                .size(32.dp)
                                                .testTag("floating_widget_expand")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.OpenInFull,
                                                contentDescription = strings.expandWidget,
                                                tint = Color.White.copy(alpha = 0.78f),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
