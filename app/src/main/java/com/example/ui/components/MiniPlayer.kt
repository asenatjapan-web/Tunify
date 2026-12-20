package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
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
import com.example.model.PlayerState
import com.example.model.Song
import com.example.util.AmbientPalette
import com.example.util.AppLanguage
import com.example.util.ArtistNormalizer
import com.example.util.ColorExtractor
import com.example.util.LocalAppLanguage
import com.example.util.appStrings
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/**
 * Minimal Spotify-style Mini-Player pinned above Bottom Navigation:
 * - ONLY: 44x44dp rounded square artwork, 1-line Title + 1-line Normalized Artist,
 *   Minimal Favorite Heart icon, clean Play/Pause icon (no heavy colored square),
 *   compact Next icon, and sleek 2dp progress bar running along the bottom edge.
 * - Subtle dynamic cover ambient glow (900ms transition) + horizontal swipe left/right
 *   to skip Next/Previous tracks smoothly.
 */
@Composable
fun MiniPlayer(
    song: Song,
    isPlaying: Boolean,
    isBuffering: Boolean,
    currentPosition: Long,
    duration: Long,
    palette: AmbientPalette,
    language: AppLanguage,
    onPlayPause: () -> Unit,
    onNext: (() -> Unit)? = null,
    onPrevious: (() -> Unit)? = null,
    onFavoriteClick: (() -> Unit)? = null,
    onClick: () -> Unit,
    streamStatus: String? = null,
    streamProgress: Float? = null,
    playbackPositionMsFlow: StateFlow<Long>? = null,
    modifier: Modifier = Modifier
) {
    val strings = appStrings()
    val displayTitle = remember(song.title) {
        song.title.trim().ifBlank { "Tunify" }
    }
    val displayArtist = remember(song.artist, strings.unknownArtist) {
        if (ArtistNormalizer.isUnknownArtist(song.artist)) strings.unknownArtist
        else song.artist.trim()
    }

    val animatedPrimaryGlow by animateColorAsState(
        targetValue = palette.primaryGlow,
        animationSpec = tween(durationMillis = 900),
        label = "miniPrimaryGlow"
    )
    val animatedAccent by animateColorAsState(
        targetValue = palette.accentColor,
        animationSpec = tween(durationMillis = 900),
        label = "miniAccent"
    )

    val baseSurface = MaterialTheme.colorScheme.surfaceContainer
    val tintedStart = lerp(baseSurface, animatedPrimaryGlow, 0.24f)
    val tintedEnd = lerp(baseSurface, animatedPrimaryGlow, 0.10f)

    // Smooth horizontal swipe gesture for Next / Previous
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { 54.dp.toPx() }
    var dragOffsetX by remember(song.id) { mutableFloatStateOf(0f) }
    val animatedOffsetX by animateFloatAsState(
        targetValue = dragOffsetX,
        animationSpec = tween(durationMillis = 120),
        label = "miniSwipeOffset"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .offset { IntOffset(animatedOffsetX.roundToInt(), 0) }
            .shadow(14.dp, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .border(
                width = 0.8.dp,
                color = Color.White.copy(alpha = 0.10f),
                shape = RoundedCornerShape(14.dp)
            )
            .pointerInput(song.id, onNext, onPrevious) {
                var totalDrag = 0f
                detectHorizontalDragGestures(
                    onDragStart = { totalDrag = 0f },
                    onHorizontalDrag = { _, dragAmount ->
                        totalDrag += dragAmount
                        dragOffsetX = (totalDrag * 0.35f).coerceIn(-48f, 48f)
                    },
                    onDragEnd = {
                        if (totalDrag <= -swipeThresholdPx) {
                            onNext?.invoke()
                        } else if (totalDrag >= swipeThresholdPx) {
                            onPrevious?.invoke()
                        }
                        dragOffsetX = 0f
                        totalDrag = 0f
                    },
                    onDragCancel = {
                        dragOffsetX = 0f
                        totalDrag = 0f
                    }
                )
            }
            .clickable(onClick = onClick)
            .testTag("mini_player"),
        color = Color.Transparent,
        tonalElevation = 0.dp
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(
                modifier = Modifier.background(
                    Brush.horizontalGradient(listOf(tintedStart, tintedEnd))
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Crisp 44x44 rounded square artwork
                    SongArtwork(
                        coverUri = song.coverUri ?: song.artworkUrl,
                        songId = song.id,
                        size = 44.dp,
                        shapeRadius = 8.dp
                    )

                    Spacer(modifier = Modifier.width(10.dp))

                    // 1-line truncated Track Title + 1-line subtle Artist Name
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = displayTitle,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.5.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.height(1.dp))
                        Text(
                            text = if (isBuffering && !streamStatus.isNullOrBlank()) {
                                streamStatus
                            } else {
                                displayArtist
                            },
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (isBuffering && !streamStatus.isNullOrBlank()) {
                                animatedAccent
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }

                    // Minimal Favorite Heart icon
                    if (onFavoriteClick != null) {
                        IconButton(
                            onClick = onFavoriteClick,
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("mini_player_favorite")
                        ) {
                            Icon(
                                imageVector = if (song.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = if (song.isFavorite) strings.removeFromFavorites else strings.addToFavorites,
                                tint = if (song.isFavorite) Color(0xFFF43F5E) else Color.White.copy(alpha = 0.72f),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    // Clean Play / Pause icon (no heavy colored square button)
                    IconButton(
                        onClick = onPlayPause,
                        modifier = Modifier
                            .size(42.dp)
                            .testTag("mini_player_play_pause")
                    ) {
                        if (isBuffering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                        } else {
                            Icon(
                                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaying) strings.nowPlayingPause else strings.nowPlayingPlay,
                                tint = Color.White,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }

                    // Compact Next icon
                    if (onNext != null) {
                        IconButton(
                            onClick = onNext,
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("mini_player_next")
                        ) {
                            Icon(
                                imageVector = Icons.Default.SkipNext,
                                contentDescription = strings.nowPlayingNext,
                                tint = Color.White.copy(alpha = 0.88f),
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }

                // Sleek 2dp progress bar running seamlessly along the bottom edge (isolated recomposition)
                MiniPlayerProgressBar(
                    isBuffering = isBuffering,
                    streamProgress = streamProgress,
                    duration = duration,
                    fallbackPosition = currentPosition,
                    playbackPositionMsFlow = playbackPositionMsFlow,
                    accentColor = animatedAccent
                )
            }
        }
    }
}

@Composable
private fun MiniPlayerProgressBar(
    isBuffering: Boolean,
    streamProgress: Float?,
    duration: Long,
    fallbackPosition: Long,
    playbackPositionMsFlow: StateFlow<Long>?,
    accentColor: Color
) {
    if (isBuffering) {
        val prep = streamProgress
        if (prep != null && prep > 0.08f && prep < 1f) {
            LinearProgressIndicator(
                progress = { prep.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = accentColor,
                trackColor = Color.White.copy(alpha = 0.14f)
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = accentColor,
                trackColor = Color.White.copy(alpha = 0.14f)
            )
        }
    } else {
        val livePos = playbackPositionMsFlow?.collectAsStateWithLifecycle()?.value ?: fallbackPosition
        val progress = if (duration > 0L) {
            (livePos.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
        } else 0f

        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp),
            color = accentColor,
            trackColor = Color.White.copy(alpha = 0.14f)
        )
    }
}

@Composable
fun MiniPlayer(
    playerState: PlayerState,
    onPlayPauseClick: () -> Unit,
    onNextClick: () -> Unit,
    onPreviousClick: () -> Unit = {},
    onFavoriteClick: (() -> Unit)? = null,
    onExpandClick: () -> Unit,
    palette: AmbientPalette? = null,
    playbackPositionMsFlow: StateFlow<Long>? = null,
    modifier: Modifier = Modifier
) {
    val song = playerState.currentSong
    val language = LocalAppLanguage.current
    AnimatedVisibility(
        visible = song != null,
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        modifier = modifier
    ) {
        if (song != null) {
            val resolvedPalette = palette ?: remember(song.id, song.title) {
                ColorExtractor.deterministicPalette(song.title)
            }
            MiniPlayer(
                song = song,
                isPlaying = playerState.isPlaying,
                isBuffering = playerState.isBuffering,
                currentPosition = playerState.currentPositionMs,
                duration = playerState.durationMs,
                palette = resolvedPalette,
                language = language,
                onPlayPause = onPlayPauseClick,
                onNext = onNextClick,
                onPrevious = onPreviousClick,
                onFavoriteClick = onFavoriteClick,
                onClick = onExpandClick,
                streamStatus = playerState.streamPreparationStatus,
                streamProgress = playerState.streamPreparationProgress,
                playbackPositionMsFlow = playbackPositionMsFlow
            )
        }
    }
}
