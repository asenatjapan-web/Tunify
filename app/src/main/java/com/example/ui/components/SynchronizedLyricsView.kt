package com.example.ui.components

import android.content.Context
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import android.content.ClipboardManager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.KeyboardDoubleArrowDown
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.lyrics.LyricsService
import com.example.model.LyricLine
import com.example.model.LyricsCandidate
import com.example.model.LyricsState
import com.example.util.AmbientPalette
import com.example.util.ColorExtractor
import com.example.util.appStrings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Binary search for the active line index: O(log N).
 * Highly efficient for continuous audio progress updates.
 * Incorporates a robust time-offset threshold to prevent jitter when scrubbing/seeking,
 * and maintains continuous accurate alignment with the MediaSession playback clock.
 */
fun findActiveLineIndex(
    lines: List<LyricLine>,
    currentPositionMs: Long,
    timeOffsetThresholdMs: Long = 120L
): Int {
    if (lines.isEmpty()) return -1
    val effectivePos = currentPositionMs + timeOffsetThresholdMs
    if (effectivePos < lines[0].timeMs) return -1

    var low = 0
    var high = lines.size - 1
    var result = -1

    while (low <= high) {
        val mid = (low + high).ushr(1)
        if (lines[mid].timeMs <= effectivePos) {
            result = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return result
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SynchronizedLyricsView(
    lyricsState: LyricsState,
    currentPositionMs: Long,
    onSeek: (Long) -> Unit,
    onRetry: () -> Unit,
    onCustomSearch: ((String) -> Unit)? = null,
    onSearchCandidates: (suspend (String) -> List<LyricsCandidate>)? = null,
    onApplyCandidate: ((LyricsCandidate) -> Unit)? = null,
    onSaveCustomLyrics: ((String) -> Unit)? = null,
    onImportLyricsFromUrl: ((String) -> Unit)? = null,
    onClearLyrics: (() -> Unit)? = null,
    onOpenFullScreen: (() -> Unit)? = null,
    palette: AmbientPalette? = null,
    coverUri: String? = null,
    useBlurredArtworkBackdrop: Boolean = false,
    modifier: Modifier = Modifier
) {
    val strings = appStrings()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val isListDragged by listState.interactionSource.collectIsDraggedAsState()

    // Persistent lyrics font scaling
    val lyricsPrefs = remember(context) { context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE) }
    var fontScale by remember { mutableFloatStateOf(lyricsPrefs.getFloat("lyrics_font_scale", 1.0f)) }
    var syncOffsetMs by remember(lyricsState.songId) { mutableLongStateOf(0L) }

    fun updateFontScale(newScale: Float) {
        val clamped = (Math.round(newScale * 20.0f) / 20.0f).coerceIn(0.70f, 2.0f)
        fontScale = clamped
        lyricsPrefs.edit().putFloat("lyrics_font_scale", clamped).apply()
    }

    var showCustomSearchDialog by remember { mutableStateOf(false) }
    var showEditLyricsDialog by remember { mutableStateOf(false) }
    var showImportUrlDialog by remember { mutableStateOf(false) }
    var importUrlText by remember { mutableStateOf("") }
    var showClearConfirmDialog by remember { mutableStateOf(false) }
    var showFontSizeDialog by remember { mutableStateOf(false) }

    // Cleanly extract primary song title + primary artist (strips YouTube channel tags, bilingual duplicates, feat/prod clutter)
    val cleanTrackMeta = remember(lyricsState.songTitle, lyricsState.artist) {
        LyricsService.parseCleanTrackMetadata(lyricsState.songTitle, lyricsState.artist)
    }
    val initialSearchQuery = cleanTrackMeta.cleanSearchQuery
    var searchQueryText by remember(initialSearchQuery) { mutableStateOf(initialSearchQuery) }
    var searchCandidatesList by remember { mutableStateOf<List<LyricsCandidate>>(emptyList()) }
    var isSearchingCandidates by remember { mutableStateOf(false) }
    var hasPerformedSearch by remember { mutableStateOf(false) }

    var customLyricsText by remember(lyricsState) {
        mutableStateOf(
            if (lyricsState.isSynced && lyricsState.lines.isNotEmpty()) {
                lyricsState.lines.joinToString("\n") { "[${formatTimeMs(it.timeMs)}] ${it.text}" }
            } else {
                lyricsState.plainLyrics
            }
        )
    }

    // Binary search for active lyric line index based strictly on audio.currentTime (currentPositionMs) with time-offset threshold
    val activeLineIndex by remember(lyricsState.lines, currentPositionMs, syncOffsetMs) {
        derivedStateOf {
            findActiveLineIndex(lyricsState.lines, currentPositionMs + syncOffsetMs, timeOffsetThresholdMs = 120L)
        }
    }

    // Auto-scroll control with smart manual scroll detection and anti-jitter hysteresis
    var isUserScrollingManually by remember { mutableStateOf(false) }
    var lastUserInteractionTime by remember { mutableLongStateOf(0L) }
    var lastScrolledIndex by remember { mutableStateOf(-1) }

    // When the user drags the list manually, pause auto-scroll
    LaunchedEffect(isListDragged) {
        if (isListDragged) {
            isUserScrollingManually = true
            lastUserInteractionTime = System.currentTimeMillis()
        }
    }

    // Timer to resume auto-scroll 3.5 seconds after manual drag ends
    LaunchedEffect(isUserScrollingManually, lastUserInteractionTime) {
        if (isUserScrollingManually && !isListDragged) {
            delay(3500)
            isUserScrollingManually = false
        }
    }

    // Continuous MediaSession position alignment without jitter or competing animations
    var lastObservedPositionMs by remember { mutableLongStateOf(currentPositionMs) }
    LaunchedEffect(currentPositionMs, activeLineIndex, isUserScrollingManually) {
        val diff = currentPositionMs - lastObservedPositionMs
        val isSeekingJump = diff < -200L || diff > 800L

        if (isSeekingJump) {
            isUserScrollingManually = false
            lastScrolledIndex = -1
        }

        if (!isUserScrollingManually && activeLineIndex >= 0 && lyricsState.lines.isNotEmpty()) {
            val targetScrollIndex = (activeLineIndex - 1).coerceAtLeast(0)
            if (targetScrollIndex != lastScrolledIndex || isSeekingJump) {
                lastScrolledIndex = targetScrollIndex
                try {
                    if (isSeekingJump) {
                        listState.scrollToItem(targetScrollIndex, 0)
                    } else {
                        listState.animateScrollToItem(
                            index = targetScrollIndex,
                            scrollOffset = 0
                        )
                    }
                } catch (_: Exception) {
                    listState.scrollToItem(targetScrollIndex, 0)
                }
            }
        }
        lastObservedPositionMs = currentPositionMs
    }

    val resolvedPalette = palette ?: remember(lyricsState.songId, lyricsState.songTitle) {
        ColorExtractor.deterministicPalette(lyricsState.songTitle.ifBlank { "Tunify" })
    }
    val animPrimary by animateColorAsState(
        targetValue = resolvedPalette.primaryGlow,
        animationSpec = tween(durationMillis = 900),
        label = "syncLyricsPrimary"
    )
    val animSecondary by animateColorAsState(
        targetValue = resolvedPalette.secondaryGlow,
        animationSpec = tween(durationMillis = 900),
        label = "syncLyricsSecondary"
    )
    val animAccent by animateColorAsState(
        targetValue = resolvedPalette.accentColor,
        animationSpec = tween(durationMillis = 900),
        label = "syncLyricsAccent"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0xFF0A0A0E))
            .testTag("synchronized_lyrics_view")
    ) {
        if (useBlurredArtworkBackdrop && !coverUri.isNullOrBlank()) {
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
                                0.0f to animPrimary.copy(alpha = 0.44f),
                                0.50f to Color(0xFF0A0A0E).copy(alpha = 0.74f),
                                1.0f to Color(0xFF0A0A0E).copy(alpha = 0.90f)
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
                                0.0f to animPrimary.copy(alpha = 0.78f),
                                0.52f to animSecondary.copy(alpha = 0.58f),
                                1.0f to Color(0xFF0E0E14)
                            )
                        )
                    )
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp)
        ) {
        when {
            lyricsState.isLoading -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(38.dp),
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 3.dp
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = strings.lyricsSearchingFast,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center
                    )
                }
            }

            // No lyrics available or match failed
            (lyricsState.errorMessage != null || (lyricsState.lines.isEmpty() && lyricsState.plainLyrics.isBlank())) -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                        modifier = Modifier.size(56.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = lyricsState.errorMessage ?: strings.noLyricsAvailable,
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(18.dp))

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                hasPerformedSearch = false
                                searchCandidatesList = emptyList()
                                searchQueryText = initialSearchQuery
                                showCustomSearchDialog = true
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(0.9f)
                        ) {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(strings.lyricsSearchBtn, fontWeight = FontWeight.Bold)
                        }

                        if (onImportLyricsFromUrl != null) {
                            OutlinedButton(
                                onClick = {
                                    importUrlText = ""
                                    showImportUrlDialog = true
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth(0.9f)
                                    .testTag("lyrics_import_url_empty_btn")
                            ) {
                                Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(strings.lyricsImportUrlBtn, fontWeight = FontWeight.Bold)
                            }
                        }

                        if (onSaveCustomLyrics != null) {
                            OutlinedButton(
                                onClick = { showEditLyricsDialog = true },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(0.9f)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(strings.lyricsManualBtn, fontWeight = FontWeight.Bold)
                            }
                        }

                        TextButton(onClick = onRetry) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.retryBtn)
                        }
                    }
                }
            }

            lyricsState.isSynced && lyricsState.lines.isNotEmpty() -> {
                // Synced Lyrics View (Spotify-like experience)
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.Schedule,
                                    contentDescription = null,
                                    modifier = Modifier.size(12.dp),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = strings.lyricsSyncedBadge,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontSize = 11.sp
                                )
                            }
                        }

                        // Toolbar with font sizing controls + action buttons
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            // Font Size Controls (A- / % / A+)
                            LyricsFontSizeBar(
                                fontScale = fontScale,
                                onScaleChange = { updateFontScale(it) },
                                onClickDialog = { showFontSizeDialog = true }
                            )

                            Spacer(modifier = Modifier.width(4.dp))

                            IconButton(
                                onClick = {
                                    hasPerformedSearch = false
                                    searchCandidatesList = emptyList()
                                    searchQueryText = initialSearchQuery
                                    showCustomSearchDialog = true
                                },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.Default.Search, contentDescription = strings.lyricsSearchBtn, modifier = Modifier.size(17.dp))
                            }

                            if (onImportLyricsFromUrl != null) {
                                IconButton(
                                    onClick = {
                                        importUrlText = ""
                                        showImportUrlDialog = true
                                    },
                                    modifier = Modifier
                                        .size(30.dp)
                                        .testTag("lyrics_import_url_toolbar_btn")
                                ) {
                                    Icon(Icons.Default.Link, contentDescription = strings.lyricsImportUrlBtn, modifier = Modifier.size(17.dp))
                                }
                            }

                            if (onSaveCustomLyrics != null) {
                                IconButton(
                                    onClick = {
                                        customLyricsText = lyricsState.lines.joinToString("\n") { "[${formatTimeMs(it.timeMs)}] ${it.text}" }
                                        showEditLyricsDialog = true
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = strings.lyricsManualBtn, modifier = Modifier.size(17.dp))
                                }
                            }

                            if (onClearLyrics != null) {
                                IconButton(
                                    onClick = { showClearConfirmDialog = true },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = strings.lyricsClearLabel, modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.error)
                                }
                            }

                            IconButton(
                                onClick = onRetry,
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = strings.retryBtn, modifier = Modifier.size(17.dp))
                            }

                            if (onOpenFullScreen != null) {
                                IconButton(
                                    onClick = onOpenFullScreen,
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Fullscreen,
                                        contentDescription = strings.fullscreenBtn,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(top = 8.dp, bottom = 64.dp),
                            verticalArrangement = Arrangement.spacedBy((12 * fontScale).dp.coerceAtLeast(8.dp)),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            itemsIndexed(
                                items = lyricsState.lines,
                                key = { index, line -> "${line.timeMs}_$index" }
                            ) { index, line ->
                                val isActive = index == activeLineIndex
                                val isPast = index < activeLineIndex

                                val textColor by animateColorAsState(
                                    targetValue = when {
                                        isActive -> Color.White
                                        isPast -> Color.White.copy(alpha = 0.56f)
                                        else -> Color.White.copy(alpha = 0.36f)
                                    },
                                    animationSpec = tween(durationMillis = 260),
                                    label = "lyricTextColor"
                                )

                                val backgroundColor by animateColorAsState(
                                    targetValue = if (isActive) Color.White.copy(alpha = 0.14f) else Color.Transparent,
                                    animationSpec = tween(durationMillis = 260),
                                    label = "lyricBgColor"
                                )

                                val lineScale by animateFloatAsState(
                                    targetValue = if (isActive) 1.03f else 1.0f,
                                    animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing),
                                    label = "lineScale"
                                )

                                val activeFontSize = (21f * fontScale).sp
                                val inactiveFontSize = (16f * fontScale).sp
                                val activeLineHeight = (29f * fontScale).sp
                                val inactiveLineHeight = (23f * fontScale).sp

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .scale(lineScale)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(backgroundColor)
                                        .clickable {
                                            // Seek audio directly to line.timeMs
                                            onSeek(line.timeMs)
                                            isUserScrollingManually = false
                                        }
                                        .padding(horizontal = 14.dp, vertical = (8 * fontScale).dp.coerceAtLeast(6.dp))
                                ) {
                                    // Word-level timestamps handling if available
                                    if (line.words.isNotEmpty() && isActive) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            line.words.forEach { word ->
                                                val isWordActive = currentPositionMs >= word.timeMs
                                                val wordColor by animateColorAsState(
                                                    targetValue = if (isWordActive) Color.White else Color.White.copy(alpha = 0.52f),
                                                    animationSpec = tween(durationMillis = 200),
                                                    label = "wordColor"
                                                )

                                                Text(
                                                    text = word.text,
                                                    color = wordColor,
                                                    fontSize = activeFontSize,
                                                    lineHeight = activeLineHeight,
                                                    fontWeight = if (isWordActive) FontWeight.ExtraBold else FontWeight.SemiBold,
                                                    modifier = Modifier.clickable {
                                                        onSeek(word.timeMs)
                                                        isUserScrollingManually = false
                                                    }
                                                )
                                            }
                                        }
                                    } else {
                                        // Standard line-level lyrics display with dynamic font scaling
                                        Text(
                                            text = line.text,
                                            color = textColor,
                                            fontSize = if (isActive) activeFontSize else inactiveFontSize,
                                            fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.Medium,
                                            lineHeight = if (isActive) activeLineHeight else inactiveLineHeight,
                                            textAlign = TextAlign.Start
                                        )
                                    }
                                }
                            }
                        }

                        // Floating "Sync Scroll" pill if user scrolled away manually
                        androidx.compose.animation.AnimatedVisibility(
                            visible = isUserScrollingManually && activeLineIndex >= 0,
                            enter = fadeIn(),
                            exit = fadeOut(),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 12.dp)
                        ) {
                            Surface(
                                onClick = {
                                    isUserScrollingManually = false
                                },
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.primary,
                                shadowElevation = 6.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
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
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                // Unsynced Lyrics Display (Plain lyrics fallback)
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                text = strings.lyricsPlainBadge,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                fontSize = 11.sp
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            // Font Size Controls for plain lyrics
                            LyricsFontSizeBar(
                                fontScale = fontScale,
                                onScaleChange = { updateFontScale(it) },
                                onClickDialog = { showFontSizeDialog = true }
                            )

                            Spacer(modifier = Modifier.width(4.dp))

                            IconButton(
                                onClick = {
                                    hasPerformedSearch = false
                                    searchCandidatesList = emptyList()
                                    searchQueryText = initialSearchQuery
                                    showCustomSearchDialog = true
                                },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.Default.Search, contentDescription = strings.lyricsSearchBtn, modifier = Modifier.size(17.dp))
                            }

                            if (onImportLyricsFromUrl != null) {
                                IconButton(
                                    onClick = {
                                        importUrlText = ""
                                        showImportUrlDialog = true
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.Link, contentDescription = strings.lyricsImportUrlBtn, modifier = Modifier.size(17.dp))
                                }
                            }

                            if (onSaveCustomLyrics != null) {
                                IconButton(
                                    onClick = {
                                        customLyricsText = lyricsState.plainLyrics
                                        showEditLyricsDialog = true
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = strings.lyricsManualBtn, modifier = Modifier.size(17.dp))
                                }
                            }

                            if (onClearLyrics != null) {
                                IconButton(
                                    onClick = { showClearConfirmDialog = true },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = strings.lyricsClearLabel, modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.error)
                                }
                            }

                            IconButton(
                                onClick = onRetry,
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = strings.retryBtn, modifier = Modifier.size(17.dp))
                            }

                            if (onOpenFullScreen != null) {
                                IconButton(
                                    onClick = onOpenFullScreen,
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Fullscreen,
                                        contentDescription = strings.fullscreenBtn,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    val plainFontSize = (17f * fontScale).sp
                    val plainLineHeight = (26f * fontScale).sp

                    LazyColumn(
                        contentPadding = PaddingValues(bottom = 32.dp, top = 6.dp),
                        verticalArrangement = Arrangement.spacedBy((10 * fontScale).dp.coerceAtLeast(6.dp)),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(lyricsState.plainLyrics.lines().filter { it.isNotBlank() }) { line ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontSize = plainFontSize,
                                    lineHeight = plainLineHeight,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = Color.White.copy(alpha = 0.90f),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
        }
    }

    // --- DIALOG: Font Size / Zoom Controls Dialog ---
    if (showFontSizeDialog) {
        AlertDialog(
            onDismissRequest = { showFontSizeDialog = false },
            icon = {
                Icon(Icons.Default.FormatSize, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            },
            title = { Text(strings.lyricsFontSizeTitle, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "${(fontScale * 100).toInt()}%",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    // Continuous Slider
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        IconButton(onClick = { updateFontScale(fontScale - 0.10f) }) {
                            Icon(Icons.Default.ZoomOut, contentDescription = "A-", tint = MaterialTheme.colorScheme.primary)
                        }
                        Slider(
                            value = fontScale,
                            onValueChange = { updateFontScale(it) },
                            valueRange = 0.75f..1.90f,
                            steps = 7,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { updateFontScale(fontScale + 0.10f) }) {
                            Icon(Icons.Default.ZoomIn, contentDescription = "A+", tint = MaterialTheme.colorScheme.primary)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        listOf(
                            "80%" to 0.80f,
                            "100%" to 1.00f,
                            "120%" to 1.20f,
                            "145%" to 1.45f,
                            "175%" to 1.75f
                        ).forEach { (label, scale) ->
                            val isSelected = Math.abs(fontScale - scale) < 0.08f
                            FilterChip(
                                selected = isSelected,
                                onClick = { updateFontScale(scale) },
                                label = { Text(label, fontSize = 11.sp, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Sync Offset Fine-Tuning (-0.5s / Reset / +0.5s)
                    Text(
                        text = "${strings.lyricsSyncOffsetLabel} (${String.format("%+.1f", syncOffsetMs / 1000f)}s)",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(onClick = { syncOffsetMs -= 500L }) { Text("-0.5s", fontSize = 12.sp) }
                        TextButton(onClick = { syncOffsetMs = 0L }) { Text(strings.lyricsResetLabel, fontSize = 12.sp) }
                        OutlinedButton(onClick = { syncOffsetMs += 500L }) { Text("+0.5s", fontSize = 12.sp) }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showFontSizeDialog = false }) {
                    Text(strings.close, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    // --- DIALOG 1: Search & Choose Candidate Results Dialog ---
    if (showCustomSearchDialog) {
        AlertDialog(
            onDismissRequest = { showCustomSearchDialog = false },
            icon = {
                Icon(Icons.Default.Search, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            },
            title = { Text(strings.lyricsSearchBtn, fontWeight = FontWeight.Bold, fontSize = 18.sp) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = searchQueryText,
                        onValueChange = { searchQueryText = it },
                        label = { Text(strings.searchPlaceholder) },
                        singleLine = true,
                        trailingIcon = {
                            if (searchQueryText.isNotBlank()) {
                                IconButton(onClick = { searchQueryText = "" }) {
                                    Icon(Icons.Default.Clear, contentDescription = strings.lyricsClearLabel)
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Search
                        ),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                if (searchQueryText.isNotBlank()) {
                                    coroutineScope.launch {
                                        isSearchingCandidates = true
                                        hasPerformedSearch = true
                                        if (onSearchCandidates != null) {
                                            searchCandidatesList = onSearchCandidates(searchQueryText.trim())
                                        }
                                        isSearchingCandidates = false
                                    }
                                }
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val quickOptions = buildList {
                            if (cleanTrackMeta.primaryTitle.isNotBlank()) add(cleanTrackMeta.primaryTitle)
                            cleanTrackMeta.altTitles
                                .filter { it.isNotBlank() && !it.equals(cleanTrackMeta.primaryTitle, ignoreCase = true) }
                                .take(1)
                                .forEach { alt ->
                                    if (cleanTrackMeta.primaryArtist.isNotBlank()) {
                                        add("${cleanTrackMeta.primaryArtist} $alt")
                                    } else {
                                        add(alt)
                                    }
                                }
                        }.distinct()

                        quickOptions.forEach { suggestion ->
                            if (!suggestion.equals(searchQueryText, ignoreCase = true)) {
                                SuggestionChip(
                                    onClick = { searchQueryText = suggestion },
                                    label = { Text(suggestion.take(28), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Candidates Search Results List or Spinner
                    if (isSearchingCandidates) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(strings.searchingLyrics, fontSize = 13.sp)
                        }
                    } else if (hasPerformedSearch && searchCandidatesList.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    strings.noSearchResults,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                TextButton(
                                    onClick = {
                                        showCustomSearchDialog = false
                                        showEditLyricsDialog = true
                                    }
                                ) {
                                    Text(strings.lyricsManualBtn, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    } else if (searchCandidatesList.isNotEmpty()) {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(searchCandidatesList) { candidate ->
                                Surface(
                                    onClick = {
                                        showCustomSearchDialog = false
                                        if (onApplyCandidate != null) {
                                            onApplyCandidate(candidate)
                                        } else if (onCustomSearch != null) {
                                            onCustomSearch(candidate.trackName)
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    tonalElevation = 2.dp,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = candidate.trackName,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 14.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val subText = buildString {
                                                if (candidate.artistName.isNotBlank()) append(candidate.artistName)
                                                if (candidate.albumName.isNotBlank()) append(" • ${candidate.albumName}")
                                                if (candidate.durationSec > 0) {
                                                    val m = candidate.durationSec / 60
                                                    val s = candidate.durationSec % 60
                                                    append(" • %02d:%02d".format(m, s))
                                                }
                                            }
                                            if (subText.isNotBlank()) {
                                                Text(
                                                    text = subText,
                                                    fontSize = 12.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = if (candidate.hasSynced) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                                        ) {
                                            Text(
                                                text = if (candidate.hasSynced) strings.lyricsSyncedBadge else strings.lyricsPlainBadge,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (candidate.hasSynced) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (searchQueryText.isNotBlank()) {
                            coroutineScope.launch {
                                isSearchingCandidates = true
                                hasPerformedSearch = true
                                if (onSearchCandidates != null) {
                                    val results = onSearchCandidates(searchQueryText.trim())
                                    searchCandidatesList = results
                                    if (results.isNotEmpty() && onApplyCandidate != null) {
                                        // Candidate list is shown
                                    } else if (onCustomSearch != null) {
                                        showCustomSearchDialog = false
                                        onCustomSearch(searchQueryText.trim())
                                    }
                                } else if (onCustomSearch != null) {
                                    showCustomSearchDialog = false
                                    onCustomSearch(searchQueryText.trim())
                                }
                                isSearchingCandidates = false
                            }
                        }
                    }
                ) {
                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(strings.navSearch, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomSearchDialog = false }) {
                    Text(strings.close)
                }
            }
        )
    }

    // --- DIALOG 2: Manual Lyrics Editor / Paster Dialog ---
    if (showEditLyricsDialog && onSaveCustomLyrics != null) {
        AlertDialog(
            onDismissRequest = { showEditLyricsDialog = false },
            icon = {
                Icon(Icons.Default.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            },
            title = { Text(strings.lyricsManualBtn, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    OutlinedTextField(
                        value = customLyricsText,
                        onValueChange = { customLyricsText = it },
                        placeholder = { Text("[00:15.30] ...") },
                        minLines = 7,
                        maxLines = 14,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showEditLyricsDialog = false
                        if (customLyricsText.isNotBlank()) {
                            onSaveCustomLyrics(customLyricsText)
                        }
                    }
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(strings.saveChanges)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditLyricsDialog = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    // --- DIALOG 3: Clear / Reset Lyrics Confirmation ---
    if (showClearConfirmDialog && onClearLyrics != null) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            icon = {
                Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            },
            title = { Text(strings.lyricsClearLabel, fontWeight = FontWeight.Bold) },
            text = {
                Text(strings.noLyricsAvailable)
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearConfirmDialog = false
                        onClearLyrics()
                    },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text(strings.lyricsClearLabel)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmDialog = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    // --- DIALOG 4: Import Lyrics From URL (Genius, Musixmatch, AZLyrics, Letras, Arabic sites, .lrc) ---
    if (showImportUrlDialog && onImportLyricsFromUrl != null) {
        AlertDialog(
            onDismissRequest = { showImportUrlDialog = false },
            icon = {
                Icon(Icons.Default.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            },
            title = { Text(strings.lyricsImportUrlTitle, fontWeight = FontWeight.Bold, fontSize = 18.sp) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = strings.lyricsImportUrlDesc,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 20.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = importUrlText,
                        onValueChange = { importUrlText = it },
                        placeholder = { Text("https://genius.com/...") },
                        singleLine = true,
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    val clip = cm?.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
                                    if (!clip.isNullOrBlank()) {
                                        importUrlText = clip
                                    }
                                }
                            ) {
                                Icon(Icons.Default.ContentPaste, contentDescription = strings.pasteLink)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lyrics_import_url_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = importUrlText.trim()
                        if (trimmed.isNotBlank()) {
                            showImportUrlDialog = false
                            onImportLyricsFromUrl(trimmed)
                        }
                    },
                    enabled = importUrlText.isNotBlank(),
                    modifier = Modifier.testTag("lyrics_import_url_confirm_btn")
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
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

/**
 * Compact toolbar widget for resizing lyrics font size
 */
@Composable
private fun LyricsFontSizeBar(
    fontScale: Float,
    onScaleChange: (Float) -> Unit,
    onClickDialog: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(1.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(horizontal = 3.dp, vertical = 2.dp)
    ) {
        IconButton(
            onClick = { onScaleChange(fontScale - 0.15f) },
            enabled = fontScale > 0.75f,
            modifier = Modifier.size(24.dp)
        ) {
            Text(
                text = "A-",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = if (fontScale > 0.75f) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
            )
        }

        Surface(
            onClick = onClickDialog,
            shape = RoundedCornerShape(4.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
            modifier = Modifier.padding(horizontal = 1.dp)
        ) {
            Text(
                text = "${(fontScale * 100).toInt()}%",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }

        IconButton(
            onClick = { onScaleChange(fontScale + 0.15f) },
            enabled = fontScale < 1.90f,
            modifier = Modifier.size(24.dp)
        ) {
            Text(
                text = "A+",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (fontScale < 1.90f) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
            )
        }
    }
}

private fun formatTimeMs(ms: Long): String {
    val totalSec = ms / 1000
    val min = totalSec / 60
    val sec = totalSec % 60
    val hundredths = (ms % 1000) / 10
    return String.format("%02d:%02d.%02d", min, sec, hundredths)
}
