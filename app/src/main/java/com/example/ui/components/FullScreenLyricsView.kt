package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardDoubleArrowDown
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.util.AmbientPalette
import com.example.util.ColorExtractor
import com.example.model.LyricLine
import com.example.model.LyricsState
import com.example.model.PlayerState
import com.example.model.Song
import com.example.util.appStrings
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun FullScreenLyricsView(
    song: Song,
    playerState: PlayerState,
    lyricsState: LyricsState,
    isArtistFollowed: Boolean = false,
    onToggleFollowArtist: (String) -> Unit = {},
    onSeek: (Long) -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onExitFullScreen: () -> Unit,
    onRetryLyrics: (() -> Unit)? = null,
    onImportLyricsFromUrl: ((String) -> Unit)? = null,
    playbackPositionMsFlow: StateFlow<Long>? = null,
    palette: AmbientPalette? = null,
    useBlurredArtworkBackdrop: Boolean = false,
    onToggleBlurredBackdrop: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    BackHandler { onExitFullScreen() }

    val strings = appStrings()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val isListDragged by listState.interactionSource.collectIsDraggedAsState()
    var showImportUrlDialog by remember { mutableStateOf(false) }
    var importUrlInput by remember { mutableStateOf("") }

    val currentPositionMs = playbackPositionMsFlow?.collectAsStateWithLifecycle()?.value ?: playerState.currentPositionMs

    // Binary search for active lyric line index with time-offset threshold for natural vocal sync
    val activeLineIndex by remember(lyricsState.lines, currentPositionMs) {
        derivedStateOf {
            findActiveLineIndex(lyricsState.lines, currentPositionMs, timeOffsetThresholdMs = 120L)
        }
    }

    var isUserScrollingManually by remember { mutableStateOf(false) }
    var lastUserInteractionTime by remember { mutableLongStateOf(0L) }
    var lastScrolledIndex by remember { mutableStateOf(-1) }

    if (isListDragged) {
        isUserScrollingManually = true
        lastUserInteractionTime = System.currentTimeMillis()
    }

    LaunchedEffect(isUserScrollingManually, lastUserInteractionTime) {
        if (isUserScrollingManually && !isListDragged) {
            delay(3500)
            isUserScrollingManually = false
        }
    }

    // Continuous MediaSession position alignment without jitter or competing animations
    var prevPos by remember { mutableLongStateOf(currentPositionMs) }
    LaunchedEffect(currentPositionMs, activeLineIndex, isUserScrollingManually) {
        val diff = currentPositionMs - prevPos
        val isSeekingJump = diff < -200L || diff > 800L

        if (isSeekingJump) {
            isUserScrollingManually = false
            lastScrolledIndex = -1
        }

        if (!isUserScrollingManually && activeLineIndex >= 0 && lyricsState.lines.isNotEmpty()) {
            val target = (activeLineIndex - 2).coerceAtLeast(0)
            if (target != lastScrolledIndex || isSeekingJump) {
                lastScrolledIndex = target
                try {
                    if (isSeekingJump) {
                        listState.scrollToItem(target, 0)
                    } else {
                        listState.animateScrollToItem(target, 0)
                    }
                } catch (_: Exception) {
                    listState.scrollToItem(target, 0)
                }
            }
        }
        prevPos = currentPositionMs
    }

    val resolvedPalette = palette ?: remember(song.id, song.title) {
        ColorExtractor.deterministicPalette(song.title)
    }
    val animTop by animateColorAsState(
        targetValue = resolvedPalette.primaryGlow,
        animationSpec = tween(durationMillis = 900),
        label = "fsLyricsTop"
    )
    val animMid by animateColorAsState(
        targetValue = resolvedPalette.secondaryGlow,
        animationSpec = tween(durationMillis = 900),
        label = "fsLyricsMid"
    )
    val animAccent by animateColorAsState(
        targetValue = resolvedPalette.accentColor,
        animationSpec = tween(durationMillis = 900),
        label = "fsLyricsAccent"
    )
    val coverUri = song.coverUri ?: song.artworkUrl

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0E))
            .testTag("fullscreen_lyrics_view")
    ) {
        if (useBlurredArtworkBackdrop && !coverUri.isNullOrBlank()) {
            // Fast 64px sampled artwork upscaled behind dark scrim -> smooth 60-120fps soft backdrop with ZERO RenderEffect lag
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(coverUri)
                    .size(64, 64)
                    .crossfade(true)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to animTop.copy(alpha = 0.42f),
                                0.45f to Color(0xFF0A0A0E).copy(alpha = 0.72f),
                                1.0f to Color(0xFF0A0A0E).copy(alpha = 0.92f)
                            )
                        )
                    )
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to animTop.copy(alpha = 0.78f),
                                0.48f to animMid.copy(alpha = 0.56f),
                                1.0f to Color(0xFF0A0A0E)
                            )
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = onExitFullScreen,
                    modifier = Modifier
                        .size(48.dp)
                        .background(Color.White.copy(alpha = 0.14f), CircleShape)
                        .testTag("fullscreen_lyrics_close")
                ) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = strings.close,
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 10.dp)
                ) {
                    Text(
                        text = song.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = song.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (onToggleBlurredBackdrop != null) {
                        IconButton(
                            onClick = { onToggleBlurredBackdrop(!useBlurredArtworkBackdrop) },
                            modifier = Modifier
                                .size(48.dp)
                                .background(
                                    if (useBlurredArtworkBackdrop) animAccent.copy(alpha = 0.35f)
                                    else Color.White.copy(alpha = 0.14f),
                                    CircleShape
                                )
                                .testTag("fullscreen_lyrics_backdrop_toggle")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Wallpaper,
                                contentDescription = "Toggle Blurred Art Backdrop",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    // Follow Artist Chip in full screen
                    FilterChip(
                        selected = isArtistFollowed,
                        onClick = { onToggleFollowArtist(song.artist) },
                        label = {
                            Text(
                                text = if (isArtistFollowed) strings.followingBtn else strings.followBtn,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isArtistFollowed) Icons.Default.Check else Icons.Default.Add,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF1DB954),
                            selectedLabelColor = Color.Black,
                            selectedLeadingIconColor = Color.Black,
                            containerColor = Color.White.copy(alpha = 0.15f),
                            labelColor = Color.White,
                            iconColor = Color.White
                        ),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .height(34.dp)
                            .testTag("fullscreen_follow_artist_btn")
                    )
                }
            }

            // Main Lyrics Area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when {
                    lyricsState.isLoading -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(44.dp),
                                color = MaterialTheme.colorScheme.primary,
                                strokeWidth = 3.dp
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = strings.lyricsSearchingFast,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                color = Color.White.copy(alpha = 0.9f)
                            )
                        }
                    }

                    lyricsState.lines.isNotEmpty() -> {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(top = 100.dp, bottom = 120.dp, start = 24.dp, end = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                            modifier = Modifier.fillMaxSize().testTag("fullscreen_lyrics_list")
                        ) {
                            itemsIndexed(lyricsState.lines) { index, line ->
                                val isActive = index == activeLineIndex

                                val scale by animateFloatAsState(
                                    targetValue = if (isActive) 1.04f else 1.0f,
                                    animationSpec = tween(300, easing = FastOutSlowInEasing),
                                    label = "scale"
                                )

                                val textColor by animateColorAsState(
                                    targetValue = if (isActive) Color.White else Color.White.copy(alpha = 0.44f),
                                    animationSpec = tween(260),
                                    label = "color"
                                )

                                val fontSize = if (isActive) 26.sp else 20.sp
                                val fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.SemiBold

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .scale(scale)
                                        .clickable {
                                            isUserScrollingManually = false
                                            onSeek(line.timeMs)
                                        }
                                        .padding(vertical = 4.dp)
                                ) {
                                    Text(
                                        text = line.text,
                                        style = MaterialTheme.typography.headlineSmall.copy(
                                            fontSize = fontSize,
                                            fontWeight = fontWeight,
                                            lineHeight = (fontSize.value * 1.35f).sp
                                        ),
                                        color = textColor,
                                        textAlign = TextAlign.Start
                                    )
                                }
                            }
                        }
                    }

                    lyricsState.plainLyrics.isNotBlank() -> {
                        LazyColumn(
                            contentPadding = PaddingValues(24.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            item {
                                Text(
                                    text = lyricsState.plainLyrics,
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontSize = 19.sp,
                                        lineHeight = 32.sp
                                    ),
                                    color = Color.White.copy(alpha = 0.85f),
                                    textAlign = TextAlign.Start
                                )
                            }
                        }
                    }

                    else -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 28.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = lyricsState.errorMessage ?: strings.noLyricsAvailable,
                                style = MaterialTheme.typography.bodyLarge,
                                color = Color.White.copy(alpha = 0.78f),
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(20.dp))
                            if (onImportLyricsFromUrl != null) {
                                Button(
                                    onClick = {
                                        importUrlInput = ""
                                        showImportUrlDialog = true
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth(0.85f)
                                        .testTag("fullscreen_import_lyrics_url_btn")
                                ) {
                                    Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(strings.lyricsImportUrlBtn, fontWeight = FontWeight.Bold)
                                }
                            }
                            if (onRetryLyrics != null) {
                                Spacer(modifier = Modifier.height(10.dp))
                                OutlinedButton(
                                    onClick = onRetryLyrics,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth(0.85f)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(strings.lyricsRetryAutoBtn, color = Color.White, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                // Resume Auto-Sync floating button if user scrolled away
                androidx.compose.animation.AnimatedVisibility(
                    visible = isUserScrollingManually && lyricsState.lines.isNotEmpty(),
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 16.dp)
                ) {
                    Surface(
                        onClick = {
                            isUserScrollingManually = false
                            if (activeLineIndex >= 0 && lyricsState.lines.isNotEmpty()) {
                                coroutineScope.launch {
                                    listState.animateScrollToItem(
                                        (activeLineIndex - 2).coerceAtLeast(0),
                                        0
                                    )
                                }
                            }
                        },
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.primary,
                        shadowElevation = 8.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.KeyboardDoubleArrowDown,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = strings.lyricsReturnSyncBtn,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }
            }

            // Bottom Mini Player Controls (Fixed LTR)
            Surface(
                color = Color(0xFF0A0A0E).copy(alpha = 0.82f),
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 12.dp)
                    ) {
                        // Timeline Scrubber (instant tap or smooth drag, zero snap-back)
                        TunifySeekBar(
                            songKey = song.id,
                            currentPositionMs = currentPositionMs,
                            durationMs = playerState.durationMs,
                            onSeek = onSeek,
                            activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.24f),
                            thumbColor = Color.White,
                            timestampColor = Color.White.copy(alpha = 0.72f),
                            timestampStyle = MaterialTheme.typography.labelSmall,
                            testTagName = "fullscreen_lyrics_slider",
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        // Transport Buttons
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    Icons.Default.SkipPrevious,
                                    contentDescription = strings.nowPlayingPrevious,
                                    tint = Color.White,
                                    modifier = Modifier.size(32.dp)
                                )
                            }

                            Surface(
                                onClick = onTogglePlayPause,
                                shape = CircleShape,
                                color = Color.White,
                                modifier = Modifier.size(56.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = if (playerState.isPlaying) strings.nowPlayingPause else strings.nowPlayingPlay,
                                        tint = Color(0xFF121212),
                                        modifier = Modifier.size(32.dp)
                                    )
                                }
                            }

                            IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    Icons.Default.SkipNext,
                                    contentDescription = strings.nowPlayingNext,
                                    tint = Color.White,
                                    modifier = Modifier.size(32.dp)
                                )
                            }

                            IconButton(onClick = onExitFullScreen, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    Icons.Default.FullscreenExit,
                                    contentDescription = strings.close,
                                    tint = Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showImportUrlDialog && onImportLyricsFromUrl != null) {
            AlertDialog(
                onDismissRequest = { showImportUrlDialog = false },
                icon = {
                    Icon(Icons.Default.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                },
                title = { Text(strings.lyricsImportUrlTitle, fontWeight = FontWeight.Bold) },
                text = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = strings.lyricsImportUrlDesc,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = importUrlInput,
                            onValueChange = { importUrlInput = it },
                            placeholder = { Text("https://genius.com/...") },
                            singleLine = true,
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        val clip = cm?.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
                                        if (!clip.isNullOrBlank()) importUrlInput = clip
                                    }
                                ) {
                                    Icon(Icons.Default.ContentPaste, contentDescription = strings.pasteLink)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val trimmed = importUrlInput.trim()
                            if (trimmed.isNotBlank()) {
                                showImportUrlDialog = false
                                onImportLyricsFromUrl(trimmed)
                            }
                        },
                        enabled = importUrlInput.isNotBlank()
                    ) {
                        Text(strings.lyricsFetchAndSyncBtn, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showImportUrlDialog = false }) {
                        Text(strings.cancel)
                    }
                }
            )
        }
    }
}
