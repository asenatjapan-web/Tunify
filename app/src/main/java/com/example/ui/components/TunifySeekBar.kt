package com.example.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.theme.tabularNums
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * Bulletproof LTR-locked Music Progress Scrubber for Tunify:
 * - Supports BOTH instant single-tap to any minute/second AND smooth horizontal drag scrubbing.
 * - Generous 44dp vertical touch target so users never miss the bar on phones.
 * - Anti-snapback pending commit hold prevents thumb jump-back while MediaPlayer finishes async seek.
 * - Guards safely against unknown/zero duration without NaN or division by zero.
 */
@Composable
fun TunifySeekBar(
    songKey: Any,
    currentPositionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    activeTrackColor: Color,
    inactiveTrackColor: Color = Color.White.copy(alpha = 0.22f),
    thumbColor: Color = Color.White,
    timestampColor: Color = Color.White.copy(alpha = 0.68f),
    timestampStyle: TextStyle = MaterialTheme.typography.labelMedium,
    trackHeight: Dp = 4.dp,
    touchHeight: Dp = 44.dp,
    testTagName: String = "tunify_seek_bar",
    modifier: Modifier = Modifier
) {
    val safeDuration = durationMs.coerceAtLeast(0L)
    val latestDuration by rememberUpdatedState(safeDuration)
    val latestOnSeek by rememberUpdatedState(onSeek)

    var isDragging by remember(songKey) { mutableStateOf(false) }
    var dragFraction by remember(songKey) { mutableFloatStateOf(0f) }
    var pendingCommitMs by remember(songKey) { mutableStateOf<Long?>(null) }
    var trackWidthPx by remember { mutableIntStateOf(0) }

    // Clear pending seek hold automatically as soon as player catches up or after 950ms timeout
    LaunchedEffect(pendingCommitMs, currentPositionMs) {
        val target = pendingCommitMs ?: return@LaunchedEffect
        if (abs(currentPositionMs - target) <= 1500L) {
            pendingCommitMs = null
        } else {
            delay(950L)
            if (pendingCommitMs == target) {
                pendingCommitMs = null
            }
        }
    }

    val displayedPositionMs = when {
        isDragging && safeDuration > 0L -> (dragFraction * safeDuration.toFloat()).toLong().coerceIn(0L, safeDuration)
        pendingCommitMs != null -> pendingCommitMs!!.coerceIn(0L, safeDuration.coerceAtLeast(pendingCommitMs!!))
        else -> currentPositionMs.coerceAtLeast(0L)
    }

    val displayedFraction = when {
        isDragging -> dragFraction.coerceIn(0f, 1f)
        safeDuration > 0L -> (displayedPositionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
        else -> 0f
    }

    val thumbRadius by animateDpAsState(
        targetValue = if (isDragging) 9.dp else 6.5.dp,
        animationSpec = tween(durationMillis = 120),
        label = "seekThumbRadius"
    )
    val thumbRadiusPx = with(androidx.compose.ui.platform.LocalDensity.current) { thumbRadius.toPx() }
    val latestThumbPadPx by rememberUpdatedState(thumbRadiusPx)

    fun xToFraction(x: Float, totalWidth: Float, padPx: Float): Float {
        if (totalWidth <= 0f) return 0f
        val usable = (totalWidth - 2f * padPx).coerceAtLeast(1f)
        return ((x - padPx) / usable).coerceIn(0f, 1f)
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(modifier = modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(touchHeight)
                    .testTag(testTagName)
                    .onSizeChanged { trackWidthPx = it.width }
                    .pointerInput(songKey) {
                        detectTapGestures { offset ->
                            val dur = latestDuration
                            val width = size.width.toFloat().takeIf { it > 0f } ?: trackWidthPx.toFloat()
                            if (dur > 0L && width > 0f) {
                                val fraction = xToFraction(offset.x, width, latestThumbPadPx)
                                val targetMs = (fraction * dur.toFloat()).toLong().coerceIn(0L, dur)
                                dragFraction = fraction
                                pendingCommitMs = targetMs
                                latestOnSeek(targetMs)
                            }
                        }
                    }
                    .pointerInput(songKey) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                val dur = latestDuration
                                val width = size.width.toFloat().takeIf { it > 0f } ?: trackWidthPx.toFloat()
                                if (dur > 0L && width > 0f) {
                                    isDragging = true
                                    dragFraction = xToFraction(offset.x, width, latestThumbPadPx)
                                }
                            },
                            onHorizontalDrag = { change, _ ->
                                val dur = latestDuration
                                val width = size.width.toFloat().takeIf { it > 0f } ?: trackWidthPx.toFloat()
                                if (dur > 0L && width > 0f) {
                                    change.consume()
                                    dragFraction = xToFraction(change.position.x, width, latestThumbPadPx)
                                }
                            },
                            onDragEnd = {
                                val dur = latestDuration
                                if (isDragging && dur > 0L) {
                                    val targetMs = (dragFraction * dur.toFloat()).toLong().coerceIn(0L, dur)
                                    pendingCommitMs = targetMs
                                    isDragging = false
                                    latestOnSeek(targetMs)
                                } else {
                                    isDragging = false
                                }
                            },
                            onDragCancel = {
                                isDragging = false
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val centerY = size.height / 2f
                    val horizontalPad = thumbRadius.toPx()
                    val startX = horizontalPad
                    val endX = (size.width - horizontalPad).coerceAtLeast(startX)
                    val usableWidth = (endX - startX).coerceAtLeast(0f)
                    val activeEndX = startX + usableWidth * displayedFraction
                    val strokePx = trackHeight.toPx()

                    // Inactive background track
                    drawLine(
                        color = inactiveTrackColor,
                        start = Offset(startX, centerY),
                        end = Offset(endX, centerY),
                        strokeWidth = strokePx,
                        cap = StrokeCap.Round
                    )

                    // Active elapsed track
                    if (activeEndX > startX) {
                        drawLine(
                            color = activeTrackColor,
                            start = Offset(startX, centerY),
                            end = Offset(activeEndX, centerY),
                            strokeWidth = strokePx,
                            cap = StrokeCap.Round
                        )
                    }

                    // Crisp glowing halo when actively dragging
                    if (isDragging) {
                        drawCircle(
                            color = activeTrackColor.copy(alpha = 0.28f),
                            radius = thumbRadius.toPx() + 5.dp.toPx(),
                            center = Offset(activeEndX, centerY)
                        )
                    }

                    // Crisp scrubber thumb
                    drawCircle(
                        color = thumbColor,
                        radius = thumbRadius.toPx(),
                        center = Offset(activeEndX, centerY)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatDuration(displayedPositionMs),
                    style = timestampStyle.tabularNums(),
                    color = timestampColor
                )
                Text(
                    text = formatDuration(safeDuration),
                    style = timestampStyle.tabularNums(),
                    color = timestampColor
                )
            }
        }
    }
}
