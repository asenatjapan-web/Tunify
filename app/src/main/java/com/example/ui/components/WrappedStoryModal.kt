package com.example.ui.components

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.service.ListeningStatsSnapshot
import com.example.ui.theme.tabularNums
import com.example.util.AppLanguage
import com.example.util.LyricCardRenderer
import com.example.util.rememberUpgradeCopy
import kotlinx.coroutines.launch
import java.io.File

private const val WRAPPED_SLIDE_COUNT = 5
private const val SLIDE_DURATION_MS = 5500

/**
 * Helper object encapsulating safe Wrapped Story slide math & formatting
 * so edge cases (0 plays, missing artwork, zero duration) never crash or produce NaN.
 */
object WrappedStoryHelper {
    fun resolveHeroCoverUri(stats: ListeningStatsSnapshot): String? {
        val topTrackCover = stats.topTracks.firstOrNull()?.coverUri?.takeIf { it.isNotBlank() }
        if (topTrackCover != null) return topTrackCover
        return stats.topArtists.firstOrNull()?.sampleCoverUri?.takeIf { it.isNotBlank() }
    }

    fun formatListeningTime(totalSeconds: Long, isArabic: Boolean): String {
        val safeSec = totalSeconds.coerceAtLeast(0L)
        val hours = safeSec / 3600L
        val mins = (safeSec % 3600L) / 60L
        return when {
            hours > 0 && isArabic -> "${hours}س ${mins}د"
            hours > 0 -> "${hours}h ${mins}m"
            mins > 0 && isArabic -> "$mins دقيقة"
            mins > 0 -> "$mins min"
            isArabic -> "$safeSec ث"
            else -> "${safeSec}s"
        }
    }

    fun nextSlideIndex(current: Int, totalSlides: Int = WRAPPED_SLIDE_COUNT): Int {
        return (current + 1).coerceAtMost((totalSlides - 1).coerceAtLeast(0))
    }

    fun prevSlideIndex(current: Int): Int {
        return (current - 1).coerceAtLeast(0)
    }
}

/**
 * Full-screen Cinematic Spotify-Style Animated "Tunify Wrapped" Story Deck.
 * - Uses the #1 Most-Played Track's cover artwork as the full-bleed animated hero background
 *   across story slides with smooth Ken Burns motion, radial glows, and dark readability scrims.
 * - Segmented progress bars at top, auto-advance timer (pauses on hold or on final slide),
 *   left/right tap navigation (RTL & LTR aware), and high-res 1080x1920 PNG share/save.
 */
@Composable
fun WrappedStoryModal(
    stats: ListeningStatsSnapshot,
    language: AppLanguage,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val copy = rememberUpgradeCopy(language)
    val isAr = language == AppLanguage.ARABIC
    val layoutDirection = if (isAr) LayoutDirection.Rtl else LayoutDirection.Ltr

    var currentSlide by remember { mutableIntStateOf(0) }
    var isPaused by remember { mutableStateOf(false) }
    var isExporting by remember { mutableStateOf(false) }

    val progressAnim = remember { Animatable(0f) }

    // Auto-advance timer across slides 0..3; slide 4 fills progress bar cleanly and stays open for sharing
    LaunchedEffect(currentSlide, isPaused, isExporting) {
        if (isPaused || isExporting) return@LaunchedEffect
        val remainingFraction = (1f - progressAnim.value).coerceIn(0f, 1f)
        val durationMs = (SLIDE_DURATION_MS * remainingFraction).toInt().coerceAtLeast(120)
        progressAnim.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = durationMs, easing = LinearEasing)
        )
        if (currentSlide < WRAPPED_SLIDE_COUNT - 1) {
            progressAnim.snapTo(0f)
            currentSlide += 1
        }
    }

    // Reset progress whenever slide changes manually
    fun goToSlide(target: Int) {
        val clamped = target.coerceIn(0, WRAPPED_SLIDE_COUNT - 1)
        scope.launch {
            progressAnim.snapTo(0f)
            currentSlide = clamped
        }
    }

    val heroCoverRaw = remember(stats) { WrappedStoryHelper.resolveHeroCoverUri(stats) }
    val resolvedHeroCover = remember(heroCoverRaw) {
        when {
            heroCoverRaw.isNullOrBlank() -> null
            heroCoverRaw.startsWith("http://") ||
                heroCoverRaw.startsWith("https://") ||
                heroCoverRaw.startsWith("content://") -> heroCoverRaw
            else -> {
                val clean = heroCoverRaw.removePrefix("file://")
                if (File(clean).exists()) File(clean) else null
            }
        }
    }

    // Ken Burns subtle zoom & drift animation for the #1 Track hero backdrop
    val infiniteTransition = rememberInfiniteTransition(label = "kenBurns")
    val heroScale by infiniteTransition.animateFloat(
        initialValue = 1.04f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "heroScale"
    )
    val heroOffsetX by infiniteTransition.animateFloat(
        initialValue = -18f,
        targetValue = 18f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 14000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "heroOffsetX"
    )
    val glowPulse by infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.80f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glowPulse"
    )

    val slideAccents = remember {
        listOf(
            Color(0xFF8B5CF6),
            Color(0xFF1DB954),
            Color(0xFFF472B6),
            Color(0xFF38BDF8),
            Color(0xFFA855F7)
        )
    }
    val activeAccent = slideAccents[currentSlide.coerceIn(slideAccents.indices)]

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF121212))
                    .testTag("wrapped_story_modal")
            ) {
                // Layer 1: Full-Bleed #1 Track Hero Cover Artwork with Ken Burns motion
                if (resolvedHeroCover != null) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(resolvedHeroCover)
                            .crossfade(true)
                            .build(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = heroScale
                                scaleY = heroScale
                                translationX = heroOffsetX
                            }
                            .alpha(0.42f)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color(0xFF1E1730),
                                        Color(0xFF121212),
                                        Color(0xFF121212)
                                    )
                                )
                            )
                    )
                }

                // Layer 2: Clean Obsidian Vignette Scrims & Soft Atmospheric Tint
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color(0xCC121212),
                                    Color(0xA6121212),
                                    Color(0xD9121212),
                                    Color(0xF7121212)
                                )
                            )
                        )
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    activeAccent.copy(alpha = 0.20f * glowPulse),
                                    Color.Transparent
                                ),
                                radius = 1000f
                            )
                        )
                )

                // Layer 3: Touch Gesture Zones (tap left/right to navigate, hold to pause)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(currentSlide, isAr) {
                            detectTapGestures(
                                onPress = {
                                    isPaused = true
                                    try {
                                        tryAwaitRelease()
                                    } finally {
                                        isPaused = false
                                    }
                                },
                                onTap = { offset ->
                                    val width = size.width.toFloat().coerceAtLeast(1f)
                                    val tappedLeftHalf = offset.x < width * 0.42f
                                    val tappedRightHalf = offset.x > width * 0.58f
                                    if (tappedLeftHalf) {
                                        if (isAr) {
                                            goToSlide(WrappedStoryHelper.nextSlideIndex(currentSlide))
                                        } else {
                                            goToSlide(WrappedStoryHelper.prevSlideIndex(currentSlide))
                                        }
                                    } else if (tappedRightHalf) {
                                        if (isAr) {
                                            goToSlide(WrappedStoryHelper.prevSlideIndex(currentSlide))
                                        } else {
                                            goToSlide(WrappedStoryHelper.nextSlideIndex(currentSlide))
                                        }
                                    } else {
                                        // Center tap advances cleanly
                                        if (currentSlide < WRAPPED_SLIDE_COUNT - 1) {
                                            goToSlide(currentSlide + 1)
                                        }
                                    }
                                }
                            )
                        }
                )

                // Layer 4: Foreground Story Chrome & Animated Slide Content
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(horizontal = 18.dp, vertical = 12.dp)
                ) {
                    // Segmented Story Progress Bars (always LTR visual order or directional)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("wrapped_progress_bars"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        for (idx in 0 until WRAPPED_SLIDE_COUNT) {
                            val barFill = when {
                                idx < currentSlide -> 1f
                                idx == currentSlide -> progressAnim.value
                                else -> 0f
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(3.5.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color.White.copy(alpha = 0.24f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(barFill)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color.White)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Top Story Header (Tunify Wrapped Badge + Pause + Close)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color.White.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, activeAccent.copy(alpha = 0.55f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = activeAccent,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "TUNIFY WRAPPED",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 1.sp
                                    ),
                                    color = Color.White
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { isPaused = !isPaused },
                                modifier = Modifier.testTag("wrapped_pause_btn")
                            ) {
                                Icon(
                                    imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                    contentDescription = if (isPaused) "Resume" else "Pause",
                                    tint = Color.White
                                )
                            }
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier.testTag("wrapped_close_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close",
                                    tint = Color.White
                                )
                            }
                        }
                    }

                    // Active Animated Slide Body
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        AnimatedContent(
                            targetState = currentSlide,
                            transitionSpec = {
                                (fadeIn(tween(340)) +
                                    slideInVertically(tween(380)) { it / 12 } +
                                    scaleIn(initialScale = 0.96f, animationSpec = tween(360))) togetherWith
                                    fadeOut(tween(220))
                            },
                            label = "wrappedSlideContent"
                        ) { slide ->
                            when (slide) {
                                0 -> SlideOneTopTrackSpotlight(
                                    stats = stats,
                                    isAr = isAr,
                                    tag = copy.wrappedSlide1Tag,
                                    headline = copy.wrappedSlide1Headline,
                                    playsSuffix = copy.statsPlaysSuffix,
                                    emptyTitle = copy.statsEmptyTitle,
                                    emptyDesc = copy.statsEmptyDesc
                                )
                                1 -> SlideTwoListeningJourney(
                                    stats = stats,
                                    isAr = isAr,
                                    tag = copy.wrappedSlide2Tag,
                                    headline = copy.wrappedSlide2Headline,
                                    totalTimeLabel = copy.statsTotalTime,
                                    totalPlaysLabel = copy.statsTotalPlays,
                                    streakLabel = copy.statsDailyStreak,
                                    daysSuffix = copy.statsDaysSuffix
                                )
                                2 -> SlideThreeTopArtist(
                                    stats = stats,
                                    isAr = isAr,
                                    tag = copy.wrappedSlide3Tag,
                                    headline = copy.wrappedSlide3Headline,
                                    playsSuffix = copy.statsPlaysSuffix,
                                    emptyTitle = copy.statsEmptyTitle
                                )
                                3 -> SlideFourTopFivePodium(
                                    stats = stats,
                                    tag = copy.wrappedSlide4Tag,
                                    headline = copy.wrappedSlide4Headline,
                                    playsSuffix = copy.statsPlaysSuffix,
                                    emptyDesc = copy.statsEmptyDesc
                                )
                                else -> SlideFivePeakAndShare(
                                    stats = stats,
                                    isAr = isAr,
                                    tag = copy.wrappedSlide5Tag,
                                    headline = copy.wrappedSlide5Headline,
                                    peakPrefix = copy.statsPeakBadgePrefix,
                                    shareLabel = copy.statsShareWrappedBtn,
                                    saveLabel = copy.statsDownloadWrappedBtn,
                                    isExporting = isExporting,
                                    onShare = {
                                        if (isExporting) return@SlideFivePeakAndShare
                                        isExporting = true
                                        scope.launch {
                                            val bmp = LyricCardRenderer.renderWrappedCard(context, stats, language)
                                            val res = LyricCardRenderer.sharePng(
                                                context = context,
                                                bitmap = bmp,
                                                fileNamePrefix = "Tunify_Wrapped",
                                                shareChooserTitle = copy.statsShareWrappedBtn
                                            )
                                            bmp.recycle()
                                            isExporting = false
                                            res.onFailure {
                                                Toast.makeText(
                                                    context,
                                                    it.localizedMessage ?: "Share failed",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    },
                                    onSave = {
                                        if (isExporting) return@SlideFivePeakAndShare
                                        isExporting = true
                                        scope.launch {
                                            val bmp = LyricCardRenderer.renderWrappedCard(context, stats, language)
                                            val res = LyricCardRenderer.savePngToGallery(context, bmp, "Tunify_Wrapped")
                                            bmp.recycle()
                                            isExporting = false
                                            res.onSuccess {
                                                Toast.makeText(context, copy.lyricCardSavedToast, Toast.LENGTH_SHORT).show()
                                            }.onFailure {
                                                Toast.makeText(
                                                    context,
                                                    it.localizedMessage ?: "Save failed",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }

                    // Bottom subtle hint
                    Text(
                        text = copy.wrappedTapHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.55f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SlideTagAndHeadline(
    tag: String,
    headline: String,
    accent: Color
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = tag,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 0.sp else 1.2.sp
            ),
            color = accent,
            textAlign = TextAlign.Center
        )
        Text(
            text = headline,
            style = MaterialTheme.typography.headlineMedium.copy(
                fontWeight = FontWeight.ExtraBold,
                lineHeight = 34.sp
            ),
            color = Color.White,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun SlideOneTopTrackSpotlight(
    stats: ListeningStatsSnapshot,
    isAr: Boolean,
    tag: String,
    headline: String,
    playsSuffix: (Int) -> String,
    emptyTitle: String,
    emptyDesc: String
) {
    val topTrack = stats.topTracks.firstOrNull()
    val animatedPlays by animateIntAsState(
        targetValue = topTrack?.plays ?: 0,
        animationSpec = tween(durationMillis = 900),
        label = "topTrackPlays"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        SlideTagAndHeadline(tag = tag, headline = headline, accent = Color(0xFFA78BFA))

        if (topTrack != null) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color(0xCC181818),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(176.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .border(2.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(22.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        SongArtwork(
                            coverUri = topTrack.coverUri,
                            songId = topTrack.songId.takeIf { it > 0L } ?: topTrack.trackKey.hashCode().toLong(),
                            size = 176.dp,
                            shapeRadius = 22.dp
                        )
                    }

                    Text(
                        text = topTrack.title,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Text(
                        text = topTrack.artistDisplay,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0xFF1DB954).copy(alpha = 0.22f),
                            border = BorderStroke(1.dp, Color(0xFF1DB954).copy(alpha = 0.65f))
                        ) {
                            Text(
                                text = playsSuffix(animatedPlays),
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold).tabularNums(),
                                color = Color(0xFF6EE7B7),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color.White.copy(alpha = 0.1f)
                        ) {
                            Text(
                                text = WrappedStoryHelper.formatListeningTime(topTrack.listeningSeconds, isAr),
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold).tabularNums(),
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = Color.Black.copy(alpha = 0.42f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = Color(0xFFA78BFA),
                        modifier = Modifier.size(52.dp)
                    )
                    Text(
                        text = emptyTitle,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = emptyDesc,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.72f),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun SlideTwoListeningJourney(
    stats: ListeningStatsSnapshot,
    isAr: Boolean,
    tag: String,
    headline: String,
    totalTimeLabel: String,
    totalPlaysLabel: String,
    streakLabel: String,
    daysSuffix: (Int) -> String
) {
    val totalMinutes = (stats.totalListeningSeconds / 60L).toInt()
    val animatedMinutes by animateIntAsState(
        targetValue = totalMinutes,
        animationSpec = tween(durationMillis = 1100),
        label = "animMinutes"
    )
    val animatedPlays by animateIntAsState(
        targetValue = stats.totalPlays,
        animationSpec = tween(durationMillis = 1000),
        label = "animPlays"
    )
    val animatedStreak by animateIntAsState(
        targetValue = stats.currentStreakDays,
        animationSpec = tween(durationMillis = 900),
        label = "animStreak"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        SlideTagAndHeadline(tag = tag, headline = headline, accent = Color(0xFF1DB954))

        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xCC181818),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Schedule,
                    contentDescription = null,
                    tint = Color(0xFF1DB954),
                    modifier = Modifier.size(30.dp)
                )
                Text(
                    text = if (stats.totalListeningSeconds < 60L && stats.totalListeningSeconds > 0L) {
                        WrappedStoryHelper.formatListeningTime(stats.totalListeningSeconds, isAr)
                    } else if (isAr) {
                        "$animatedMinutes دقيقة"
                    } else {
                        "$animatedMinutes min"
                    },
                    style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.ExtraBold).tabularNums(),
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = totalTimeLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xCC181818),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                modifier = Modifier.weight(1f)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color(0xFFA78BFA))
                    Text(
                        text = animatedPlays.toString(),
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold).tabularNums(),
                        color = Color.White
                    )
                    Text(
                        text = totalPlaysLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xCC181818),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                modifier = Modifier.weight(1f)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.LocalFireDepartment, contentDescription = null, tint = Color(0xFFF59E0B))
                    Text(
                        text = daysSuffix(animatedStreak),
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold).tabularNums(),
                        color = Color.White
                    )
                    Text(
                        text = streakLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun SlideThreeTopArtist(
    stats: ListeningStatsSnapshot,
    isAr: Boolean,
    tag: String,
    headline: String,
    playsSuffix: (Int) -> String,
    emptyTitle: String
) {
    val topArtist = stats.topArtists.firstOrNull()
    val animPlays by animateIntAsState(
        targetValue = topArtist?.plays ?: 0,
        animationSpec = tween(durationMillis = 900),
        label = "topArtistPlays"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        SlideTagAndHeadline(tag = tag, headline = headline, accent = Color(0xFFF472B6))

        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xCC181818),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (topArtist != null) {
                    Box(
                        modifier = Modifier
                            .size(156.dp)
                            .clip(CircleShape)
                            .border(3.dp, Color(0xFFF472B6), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        SongArtwork(
                            coverUri = topArtist.sampleCoverUri,
                            songId = topArtist.canonicalArtistId.hashCode().toLong(),
                            size = 156.dp,
                            shapeRadius = 78.dp
                        )
                    }
                    Text(
                        text = if (isAr) topArtist.displayNameAr else topArtist.displayName,
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0xFFF472B6).copy(alpha = 0.22f)
                        ) {
                            Text(
                                text = playsSuffix(animPlays),
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold).tabularNums(),
                                color = Color(0xFFFBCFE8),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color.White.copy(alpha = 0.1f)
                        ) {
                            Text(
                                text = WrappedStoryHelper.formatListeningTime(topArtist.listeningSeconds, isAr),
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold).tabularNums(),
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }
                    }
                } else {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null,
                        tint = Color(0xFFF472B6),
                        modifier = Modifier.size(56.dp)
                    )
                    Text(
                        text = emptyTitle,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun SlideFourTopFivePodium(
    stats: ListeningStatsSnapshot,
    tag: String,
    headline: String,
    playsSuffix: (Int) -> String,
    emptyDesc: String
) {
    val tracks = stats.topTracks.take(5)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SlideTagAndHeadline(tag = tag, headline = headline, accent = Color(0xFF38BDF8))

        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xCC181818),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (tracks.isEmpty()) {
                    Text(
                        text = emptyDesc,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.72f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp)
                    )
                } else {
                    tracks.forEachIndexed { idx, track ->
                        val rankColor = if (idx == 0) Color(0xFF1DB954) else Color(0xFF38BDF8)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White.copy(alpha = if (idx == 0) 0.12f else 0.05f))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "#${idx + 1}",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold).tabularNums(),
                                color = rankColor,
                                modifier = Modifier.width(34.dp)
                            )
                            SongArtwork(
                                coverUri = track.coverUri,
                                songId = track.songId.takeIf { it > 0L } ?: track.trackKey.hashCode().toLong(),
                                size = 44.dp,
                                shapeRadius = 10.dp
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = track.artistDisplay,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = playsSuffix(track.plays),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold).tabularNums(),
                                color = rankColor
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SlideFivePeakAndShare(
    stats: ListeningStatsSnapshot,
    isAr: Boolean,
    tag: String,
    headline: String,
    peakPrefix: String,
    shareLabel: String,
    saveLabel: String,
    isExporting: Boolean,
    onShare: () -> Unit,
    onSave: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        SlideTagAndHeadline(tag = tag, headline = headline, accent = Color(0xFFC084FC))

        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xCC181818),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Color(0x33A855F7)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.NightsStay,
                        contentDescription = null,
                        tint = Color(0xFFE9D5FF),
                        modifier = Modifier.size(28.dp)
                    )
                }
                Text(
                    text = peakPrefix,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.7f)
                )
                Text(
                    text = if (isAr) stats.peakBadge.labelAr else stats.peakBadge.labelEn,
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                    color = Color(0xFFE9D5FF),
                    textAlign = TextAlign.Center
                )

                val maxHour = (stats.hourlyDistribution.maxOrNull() ?: 1L).coerceAtLeast(1L)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    stats.hourlyDistribution.forEachIndexed { hour, sec ->
                        val frac = (sec.toFloat() / maxHour.toFloat()).coerceIn(0.10f, 1f)
                        val isPeak = hour == stats.peakBadge.peakHour && sec > 0L
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height((44f * frac).dp)
                                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                .background(
                                    if (isPeak) Color(0xFF1DB954)
                                    else Color(0xFFA855F7).copy(alpha = if (sec > 0L) 0.78f else 0.18f)
                                )
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onShare,
                enabled = !isExporting,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF1DB954),
                    contentColor = Color.Black
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("wrapped_story_share_btn")
            ) {
                if (isExporting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = Color.Black,
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = shareLabel, fontWeight = FontWeight.ExtraBold)
                }
            }

            OutlinedButton(
                onClick = onSave,
                enabled = !isExporting,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.2.dp, Color.White.copy(alpha = 0.28f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("wrapped_story_save_btn")
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = saveLabel, fontWeight = FontWeight.Bold)
            }
        }
    }
}
