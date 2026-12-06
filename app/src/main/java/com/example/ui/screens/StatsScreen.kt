package com.example.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NightsStay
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.filled.AutoAwesome
import com.example.service.ArtistStatEntry
import com.example.service.ListeningStatsSnapshot
import com.example.service.TrackStatEntry
import com.example.ui.components.SongArtwork
import com.example.ui.components.WrappedStoryModal
import com.example.ui.theme.tabularNums
import com.example.util.AppLanguage
import com.example.util.LyricCardRenderer
import com.example.util.rememberUpgradeCopy
import kotlinx.coroutines.launch

/**
 * Polished "إحصائياتك / Stats" ("Tunify Wrapped") Screen:
 * - 4 summary stat cards (Total Time, Total Plays, #1 Top Artist, Daily Streak)
 * - Listening Peak Badge + 24-hour activity sparkline
 * - Top 5 Tracks with accurate per-track covers & animated horizontal bars
 * - Top 5 Artists (100% deduplicated via canonicalArtistId)
 * - Share My Wrapped Card (1080x1920 PNG) & Download PNG
 */
@Composable
fun StatsScreen(
    stats: ListeningStatsSnapshot,
    language: AppLanguage,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val copy = rememberUpgradeCopy(language)
    val isAr = language == AppLanguage.ARABIC
    var isExporting by remember { mutableStateOf(false) }
    var showWrappedStory by remember { mutableStateOf(false) }

    val totalHours = stats.totalListeningSeconds / 3600L
    val totalMinutes = (stats.totalListeningSeconds % 3600L) / 60L
    val formattedTotalTime = remember(stats.totalListeningSeconds, isAr) {
        when {
            totalHours > 0 && isAr -> "${totalHours}س ${totalMinutes}د"
            totalHours > 0 -> "${totalHours}h ${totalMinutes}m"
            totalMinutes > 0 && isAr -> "$totalMinutes دقيقة"
            totalMinutes > 0 -> "$totalMinutes min"
            isAr -> "${stats.totalListeningSeconds} ث"
            else -> "${stats.totalListeningSeconds}s"
        }
    }

    val topArtistName = stats.topArtists.firstOrNull()?.let {
        if (isAr) it.displayNameAr else it.displayName
    } ?: "—"

    val maxTrackPlays = (stats.topTracks.maxOfOrNull { it.plays } ?: 1).coerceAtLeast(1)
    val maxArtistSec = (stats.topArtists.maxOfOrNull { it.listeningSeconds } ?: 1L).coerceAtLeast(1L)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
                        0.26f to Color.Transparent,
                        1.0f to Color.Transparent
                    )
                )
            )
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Top Bar
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("stats_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = Color.White
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = copy.statsTitle,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = copy.statsSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            // Cinematic Animated Wrapped Story Launch Hero Card (#1 Track Backdrop Preview)
            item {
                val topTrack = stats.topTracks.firstOrNull()
                Surface(
                    onClick = { showWrappedStory = true },
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.90f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("stats_launch_wrapped_story_btn")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.08f)
                                    )
                                )
                            )
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (topTrack != null) {
                            SongArtwork(
                                coverUri = topTrack.coverUri,
                                songId = topTrack.songId.takeIf { it > 0L } ?: topTrack.trackKey.hashCode().toLong(),
                                size = 56.dp,
                                shapeRadius = 14.dp
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = copy.wrappedPlayStoryTitle,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = copy.wrappedPlayStorySubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = copy.wrappedPlayStoryTitle,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }

            // 2x2 Summary Stat Cards
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SummaryStatCard(
                            label = copy.statsTotalTime,
                            value = formattedTotalTime,
                            icon = Icons.Default.Schedule,
                            accent = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        SummaryStatCard(
                            label = copy.statsTotalPlays,
                            value = stats.totalPlays.toString(),
                            icon = Icons.Default.PlayArrow,
                            accent = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SummaryStatCard(
                            label = copy.statsTopArtist,
                            value = topArtistName,
                            icon = Icons.Default.Person,
                            accent = Color(0xFFF472B6),
                            modifier = Modifier.weight(1f)
                        )
                        SummaryStatCard(
                            label = copy.statsDailyStreak,
                            value = copy.statsDaysSuffix(stats.currentStreakDays),
                            icon = Icons.Default.LocalFireDepartment,
                            accent = Color(0xFFF59E0B),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Peak Listening Badge + 24h Sparkline Card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.90f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.07f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.NightsStay,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = copy.statsPeakBadgePrefix,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.65f)
                                )
                                Text(
                                    text = if (isAr) stats.peakBadge.labelAr else stats.peakBadge.labelEn,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }

                        // Compact 24h hourly listening sparkline
                        val maxHour = (stats.hourlyDistribution.maxOrNull() ?: 1L).coerceAtLeast(1L)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp),
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            stats.hourlyDistribution.forEachIndexed { hour, sec ->
                                val frac = (sec.toFloat() / maxHour.toFloat()).coerceIn(0.08f, 1f)
                                val isPeak = hour == stats.peakBadge.peakHour && sec > 0L
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height((42f * frac).dp)
                                        .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                        .background(
                                            if (isPeak) MaterialTheme.colorScheme.secondary
                                            else MaterialTheme.colorScheme.primary.copy(alpha = if (sec > 0L) 0.72f else 0.16f)
                                        )
                                )
                            }
                        }
                    }
                }
            }

            // Share & Download Wrapped Card CTA
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            if (isExporting) return@Button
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
                                    Toast.makeText(context, it.localizedMessage ?: "Share failed", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        enabled = !isExporting,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("stats_share_wrapped_btn")
                    ) {
                        if (isExporting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(copy.statsShareWrappedBtn, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            if (isExporting) return@OutlinedButton
                            isExporting = true
                            scope.launch {
                                val bmp = LyricCardRenderer.renderWrappedCard(context, stats, language)
                                val res = LyricCardRenderer.savePngToGallery(context, bmp, "Tunify_Wrapped")
                                bmp.recycle()
                                isExporting = false
                                res.onSuccess {
                                    Toast.makeText(context, copy.lyricCardSavedToast, Toast.LENGTH_SHORT).show()
                                }.onFailure {
                                    Toast.makeText(context, it.localizedMessage ?: "Save failed", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        enabled = !isExporting,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        modifier = Modifier
                            .height(50.dp)
                            .testTag("stats_save_wrapped_btn")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = copy.statsDownloadWrappedBtn, modifier = Modifier.size(20.dp))
                    }
                }
            }

            if (stats.topTracks.isEmpty() && stats.topArtists.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.90f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.MusicNote,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(40.dp)
                            )
                            Text(
                                text = copy.statsEmptyTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = copy.statsEmptyDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.65f)
                            )
                        }
                    }
                }
            }

            // Top 5 Tracks
            if (stats.topTracks.isNotEmpty()) {
                item {
                    Text(
                        text = copy.statsTop5Tracks,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
                itemsIndexed(stats.topTracks, key = { _, t -> t.trackKey }) { index, track ->
                    TopTrackStatRow(
                        rank = index + 1,
                        entry = track,
                        fraction = (track.plays.toFloat() / maxTrackPlays.toFloat()).coerceIn(0.12f, 1f),
                        playsLabel = copy.statsPlaysSuffix(track.plays)
                    )
                }
            }

            // Top 5 Deduplicated Artists
            if (stats.topArtists.isNotEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = copy.statsTop5Artists,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
                itemsIndexed(stats.topArtists, key = { _, a -> a.canonicalArtistId }) { index, artist ->
                    TopArtistStatRow(
                        rank = index + 1,
                        entry = artist,
                        isArabic = isAr,
                        fraction = (artist.listeningSeconds.toFloat() / maxArtistSec.toFloat()).coerceIn(0.12f, 1f),
                        playsLabel = copy.statsPlaysSuffix(artist.plays)
                    )
                }
            }
        }

        if (showWrappedStory) {
            WrappedStoryModal(
                stats = stats,
                language = language,
                onDismiss = { showWrappedStory = false }
            )
        }
    }
}

@Composable
private fun SummaryStatCard(
    label: String,
    value: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.90f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.07f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge.tabularNums(),
                fontWeight = FontWeight.ExtraBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TopTrackStatRow(
    rank: Int,
    entry: TrackStatEntry,
    fraction: Float,
    playsLabel: String
) {
    val animatedFrac by animateFloatAsState(
        targetValue = fraction,
        animationSpec = tween(durationMillis = 700),
        label = "trackBar"
    )
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.90f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "$rank",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold
                ).tabularNums(),
                color = if (rank == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(26.dp)
            )
            SongArtwork(
                coverUri = entry.coverUri,
                songId = entry.songId.takeIf { it > 0L } ?: entry.trackKey.hashCode().toLong(),
                size = 48.dp,
                shapeRadius = 10.dp
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = playsLabel,
                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = entry.artistDisplay,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedFrac)
                            .height(5.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primary,
                                        MaterialTheme.colorScheme.secondary
                                    )
                                )
                            )
                    )
                }
            }
        }
    }
}

@Composable
private fun TopArtistStatRow(
    rank: Int,
    entry: ArtistStatEntry,
    isArabic: Boolean,
    fraction: Float,
    playsLabel: String
) {
    val animatedFrac by animateFloatAsState(
        targetValue = fraction,
        animationSpec = tween(durationMillis = 700),
        label = "artistBar"
    )
    val mins = (entry.listeningSeconds / 60L).coerceAtLeast(1L)
    val timeLabel = if (isArabic) "$mins د • $playsLabel" else "${mins}m • $playsLabel"

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.90f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "#$rank",
                style = MaterialTheme.typography.titleSmall.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold
                ).tabularNums(),
                color = if (rank == 1) Color(0xFFF59E0B) else MaterialTheme.colorScheme.primary,
                modifier = Modifier.width(30.dp)
            )
            SongArtwork(
                coverUri = entry.sampleCoverUri,
                songId = entry.canonicalArtistId.hashCode().toLong(),
                size = 46.dp,
                shapeRadius = 23.dp
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isArabic) entry.displayNameAr else entry.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = timeLabel,
                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedFrac)
                            .height(5.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.secondary,
                                        MaterialTheme.colorScheme.primary
                                    )
                                )
                            )
                    )
                }
            }
        }
    }
}
