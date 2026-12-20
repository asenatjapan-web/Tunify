package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.download.YouTubeSearchEngine
import com.example.model.AudioDeviceType
import com.example.model.AudioFxMode
import com.example.model.AudioOutputDevice
import com.example.model.LyricsCandidate
import com.example.model.LyricsState
import com.example.model.PlayerState
import com.example.model.RepeatMode
import com.example.model.Song
import com.example.ui.components.AudioFxBottomSheet
import com.example.ui.components.FullScreenLyricsView
import com.example.ui.components.SongArtwork
import com.example.ui.components.SynchronizedLyricsView
import com.example.ui.components.TunifySeekBar
import com.example.ui.components.formatDuration
import com.example.ui.components.getDeviceIcon
import com.example.ui.theme.tabularNums
import com.example.util.AmbientPalette
import com.example.util.AppLanguage
import com.example.util.ArtistNormalizer
import com.example.util.ColorExtractor
import com.example.util.LocalAppLanguage
import com.example.util.appStrings
import com.example.util.rememberUpgradeCopy
import kotlinx.coroutines.flow.StateFlow
import java.io.File

private val SpotifyGreen = Color(0xFF1DB954)
private val DeepCanvas = Color(0xFF0A0A0E)
private val AboutCardSurface = Color(0xFF18181D)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    playerState: PlayerState,
    lyricsState: LyricsState,
    palette: AmbientPalette? = null,
    isArtistFollowed: Boolean = false,
    isFloatingWidgetActive: Boolean = false,
    currentAudioDevice: AudioOutputDevice? = null,
    onAudioOutputClick: (() -> Unit)? = null,
    onToggleFollowArtist: (String) -> Unit = {},
    onClose: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onToggleFavorite: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onDownloadSong: ((Song) -> Unit)? = null,
    onSelectQueueSong: (Song) -> Unit,
    onSelectFxMode: (AudioFxMode) -> Unit = {},
    onReverbIntensityChange: (Float) -> Unit = {},
    onCrossfadeChange: (Int) -> Unit = {},
    onOpenLyricCard: (Song) -> Unit = {},
    onToggleFloatingWidget: () -> Unit = {},
    onRetryLyrics: () -> Unit,
    onCustomSearchLyrics: ((String) -> Unit)? = null,
    onSearchCandidates: (suspend (String) -> List<LyricsCandidate>)? = null,
    onApplyCandidate: ((LyricsCandidate) -> Unit)? = null,
    onSaveCustomLyrics: ((String) -> Unit)? = null,
    onImportLyricsFromUrl: ((String) -> Unit)? = null,
    onClearLyrics: (() -> Unit)? = null,
    playbackPositionMsFlow: StateFlow<Long>? = null,
    artistSpotlight: YouTubeSearchEngine.ArtistSpotlightInfo? = null,
    artistLibrarySongCount: Int = 0,
    onToggleBassClarity: (Boolean) -> Unit = {},
    sleepTimerRemainingMs: Long? = null,
    sleepTimerEndOfTrack: Boolean = false,
    onSetSleepTimerMinutes: (Int) -> Unit = {},
    onSetSleepTimerEndOfTrack: () -> Unit = {},
    useBlurredLyricsBackdrop: Boolean = false,
    onToggleBlurredLyricsBackdrop: ((Boolean) -> Unit)? = null,
    onOpenArtistProfile: (artistName: String, avatarUrl: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val strings = appStrings()
    val language: AppLanguage = LocalAppLanguage.current
    val isArabic = language == AppLanguage.ARABIC
    val copy = rememberUpgradeCopy(language)
    val context = LocalContext.current
    val song = playerState.currentSong ?: return

    val displayTitle = remember(song.title) {
        song.title.trim().ifBlank { "Tunify" }
    }
    val displayArtist = remember(song.artist, strings.unknownArtist) {
        if (ArtistNormalizer.isUnknownArtist(song.artist)) strings.unknownArtist
        else song.artist.trim()
    }
    val coverUri = song.coverUri ?: song.artworkUrl

    val resolvedPalette = palette ?: remember(song.id, song.title) {
        ColorExtractor.deterministicPalette(song.title)
    }

    val animatedPrimaryGlow by animateColorAsState(
        targetValue = resolvedPalette.primaryGlow,
        animationSpec = tween(durationMillis = 900),
        label = "npPrimaryGlow"
    )
    val animatedSecondaryGlow by animateColorAsState(
        targetValue = resolvedPalette.secondaryGlow,
        animationSpec = tween(durationMillis = 900),
        label = "npSecondaryGlow"
    )
    val animatedAccent by animateColorAsState(
        targetValue = resolvedPalette.accentColor,
        animationSpec = tween(durationMillis = 900),
        label = "npAccent"
    )

    var showQueueSheet by remember { mutableStateOf(false) }
    var showFxSheet by remember { mutableStateOf(false) }
    var showSleepTimerSheet by remember { mutableStateOf(false) }
    var showTopOptionsMenu by remember { mutableStateOf(false) }
    var showLyricsView by remember { mutableStateOf(false) }
    var isFullScreenLyrics by remember { mutableStateOf(false) }
    var isBioExpanded by remember(song.id, displayArtist) { mutableStateOf(false) }

    if (isFullScreenLyrics) {
        FullScreenLyricsView(
            song = song,
            playerState = playerState,
            lyricsState = lyricsState,
            isArtistFollowed = isArtistFollowed,
            onToggleFollowArtist = onToggleFollowArtist,
            onSeek = onSeek,
            onTogglePlayPause = onTogglePlayPause,
            onNext = onNext,
            onPrevious = onPrevious,
            onExitFullScreen = { isFullScreenLyrics = false },
            onRetryLyrics = onRetryLyrics,
            onImportLyricsFromUrl = onImportLyricsFromUrl,
            playbackPositionMsFlow = playbackPositionMsFlow,
            palette = resolvedPalette,
            useBlurredArtworkBackdrop = useBlurredLyricsBackdrop,
            onToggleBlurredBackdrop = onToggleBlurredLyricsBackdrop,
            modifier = modifier
        )
        return
    }

    val scrollState = rememberScrollState()
    val hasSleepTimer = sleepTimerEndOfTrack || (sleepTimerRemainingMs != null && sleepTimerRemainingMs > 0L)
    val activeDeviceLabel = remember(currentAudioDevice, isArabic) {
        currentAudioDevice?.shortLabel(isArabic)
            ?: if (isArabic) "سماعة الهاتف" else "Phone Speaker"
    }
    val isExternalOutputActive = currentAudioDevice != null && currentAudioDevice.type != AudioDeviceType.SPEAKER

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(DeepCanvas)
            .testTag("now_playing_screen")
    ) {
        val viewportHeight = maxHeight.coerceAtLeast(560.dp)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .background(DeepCanvas)
        ) {
            // ==================== 1. FULL-BLEED SPOTIFY HERO VIEWPORT ====================
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(viewportHeight)
            ) {
                // Edge-to-edge Full-Bleed Artwork or Dynamic Lyrics Gradient Canvas
                if (showLyricsView) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to animatedPrimaryGlow.copy(alpha = 0.56f),
                                        0.48f to animatedSecondaryGlow.copy(alpha = 0.34f),
                                        1.0f to DeepCanvas
                                    )
                                )
                            )
                    )
                } else {
                    FullBleedArtworkCanvas(
                        coverUri = coverUri,
                        primaryGlow = animatedPrimaryGlow,
                        secondaryGlow = animatedSecondaryGlow,
                        modifier = Modifier.fillMaxSize()
                    )
                    // Spotify-authentic bottom-to-top dark scrim for crystal-clear controls
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to DeepCanvas.copy(alpha = 0.30f),
                                        0.38f to DeepCanvas.copy(alpha = 0.24f),
                                        0.62f to DeepCanvas.copy(alpha = 0.58f),
                                        0.86f to DeepCanvas.copy(alpha = 0.94f),
                                        1.0f to DeepCanvas.copy(alpha = 0.98f)
                                    )
                                )
                            )
                    )
                }

                // Overlay Foreground UI inside Full-Bleed Viewport
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Top Bar: Minimize Chevron | Playing From... | ... Options
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("now_playing_close")
                        ) {
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = strings.back,
                                tint = Color.White,
                                modifier = Modifier.size(30.dp)
                            )
                        }

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp)
                        ) {
                            Text(
                                text = strings.playingFromLibrary,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    letterSpacing = if (isArabic) 0.sp else 0.6.sp,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 11.sp
                                ),
                                color = Color.White.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = song.album.ifBlank { "Tunify" },
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                ),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Box {
                            IconButton(
                                onClick = { showTopOptionsMenu = true },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("now_playing_options_menu")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "Options",
                                    tint = Color.White
                                )
                            }
                            DropdownMenu(
                                expanded = showTopOptionsMenu,
                                onDismissRequest = { showTopOptionsMenu = false }
                            ) {
                                if (!song.isDownloaded && onDownloadSong != null) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = strings.downloadBtn,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Download,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        },
                                        onClick = {
                                            showTopOptionsMenu = false
                                            onDownloadSong(song)
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(strings.addToPlaylist) },
                                    leadingIcon = { Icon(Icons.Default.PlaylistAdd, contentDescription = null) },
                                    onClick = {
                                        showTopOptionsMenu = false
                                        onAddToPlaylist(song)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(copy.lyricCardShort) },
                                    leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
                                    onClick = {
                                        showTopOptionsMenu = false
                                        onOpenLyricCard(song)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(copy.sleepTimerShort) },
                                    leadingIcon = { Icon(Icons.Default.Bedtime, contentDescription = null) },
                                    onClick = {
                                        showTopOptionsMenu = false
                                        showSleepTimerSheet = true
                                    }
                                )
                                if (!ArtistNormalizer.isUnknownArtist(song.artist)) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = if (isArtistFollowed) {
                                                    "${strings.followingBtn}: $displayArtist"
                                                } else {
                                                    "${strings.followBtn}: $displayArtist"
                                                },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = if (isArtistFollowed) SpotifyGreen else MaterialTheme.colorScheme.onSurface
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (isArtistFollowed) Icons.Default.Check else Icons.Default.PersonAdd,
                                                contentDescription = null,
                                                tint = if (isArtistFollowed) SpotifyGreen else MaterialTheme.colorScheme.onSurface
                                            )
                                        },
                                        onClick = {
                                            showTopOptionsMenu = false
                                            onToggleFollowArtist(displayArtist)
                                        }
                                    )
                                }
                                if (onAudioOutputClick != null) {
                                    DropdownMenuItem(
                                        text = { Text(activeDeviceLabel) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = getDeviceIcon(currentAudioDevice?.type ?: AudioDeviceType.SPEAKER),
                                                contentDescription = null
                                            )
                                        },
                                        onClick = {
                                            showTopOptionsMenu = false
                                            onAudioOutputClick()
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Compact Cover / Synced Lyrics Pill Switcher + Floating Mini-Widget button
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = Color.Black.copy(alpha = 0.36f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    onClick = { showLyricsView = false },
                                    shape = RoundedCornerShape(18.dp),
                                    color = if (!showLyricsView) Color.White.copy(alpha = 0.22f) else Color.Transparent,
                                    modifier = Modifier.testTag("now_playing_tab_cover")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.MusicNote,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp),
                                            tint = if (!showLyricsView) Color.White else Color.White.copy(alpha = 0.65f)
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = strings.nowPlayingArtworkTab,
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                            color = if (!showLyricsView) Color.White else Color.White.copy(alpha = 0.65f)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(3.dp))

                                Surface(
                                    onClick = { showLyricsView = true },
                                    shape = RoundedCornerShape(18.dp),
                                    color = if (showLyricsView) Color.White.copy(alpha = 0.22f) else Color.Transparent,
                                    modifier = Modifier.testTag("now_playing_toggle_lyrics")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Mic,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp),
                                            tint = if (showLyricsView) Color.White else Color.White.copy(alpha = 0.65f)
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = strings.nowPlayingLyricsTab,
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                            color = if (showLyricsView) Color.White else Color.White.copy(alpha = 0.65f)
                                        )
                                    }
                                }

                                if (showLyricsView) {
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Surface(
                                        onClick = { isFullScreenLyrics = true },
                                        shape = RoundedCornerShape(18.dp),
                                        color = Color.White,
                                        modifier = Modifier.testTag("btn_open_fullscreen_lyrics")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Fullscreen,
                                                contentDescription = strings.fullscreenBtn,
                                                modifier = Modifier.size(15.dp),
                                                tint = DeepCanvas
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = strings.fullscreenBtn,
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                color = DeepCanvas
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.width(6.dp))

                        // Compact Floating Mini-Widget Quick Toggle (48dp accessible touch target)
                        IconButton(
                            onClick = onToggleFloatingWidget,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("now_playing_widget_button")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isFloatingWidgetActive) SpotifyGreen.copy(alpha = 0.25f)
                                        else Color.Black.copy(alpha = 0.34f)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PictureInPictureAlt,
                                    contentDescription = copy.floatingWidgetShort,
                                    tint = if (isFloatingWidgetActive) SpotifyGreen else Color.White.copy(alpha = 0.84f),
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }

                    // Middle Stage: Synced Lyrics Box (when active) OR Open Full-Bleed Canvas Space
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("now_playing_center_container"),
                        contentAlignment = Alignment.Center
                    ) {
                        if (showLyricsView) {
                            NowPlayingSynchronizedLyricsContainer(
                                lyricsState = lyricsState,
                                fallbackPositionMs = playerState.currentPositionMs,
                                playbackPositionMsFlow = playbackPositionMsFlow,
                                onSeek = onSeek,
                                onRetry = onRetryLyrics,
                                onCustomSearch = onCustomSearchLyrics,
                                onSearchCandidates = onSearchCandidates,
                                onApplyCandidate = onApplyCandidate,
                                onSaveCustomLyrics = onSaveCustomLyrics,
                                onImportLyricsFromUrl = onImportLyricsFromUrl,
                                onClearLyrics = onClearLyrics,
                                onOpenFullScreen = { isFullScreenLyrics = true },
                                palette = resolvedPalette,
                                coverUri = coverUri,
                                useBlurredArtworkBackdrop = useBlurredLyricsBackdrop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(vertical = 8.dp)
                            )
                        }
                    }

                    // ==================== 2. EXACT SPOTIFY LOWER CONTROL LAYOUT ====================
                    // Track Row: 48dp Rounded Thumbnail + Title & Artist + Circular Liked ✓ / +
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SongArtwork(
                            coverUri = coverUri,
                            songId = song.id,
                            size = 48.dp,
                            shapeRadius = 8.dp
                        )

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = displayTitle,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 20.sp
                                ),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            val canOpenArtist = !ArtistNormalizer.isUnknownArtist(song.artist)
                            val resolvedArtistAvatar = artistSpotlight?.avatarUrl ?: coverUri ?: ""
                            Text(
                                text = displayArtist,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = Color.White.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (canOpenArtist) {
                                    Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { onOpenArtistProfile(displayArtist, resolvedArtistAvatar) }
                                        .padding(vertical = 2.dp)
                                        .testTag("now_playing_artist_name")
                                } else {
                                    Modifier
                                }
                            )
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        // Spotify Circular Saved Checkmark (✓) / Add (+) Toggle
                        IconButton(
                            onClick = { onToggleFavorite(song) },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("now_playing_favorite")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(if (song.isFavorite) SpotifyGreen else Color.Transparent)
                                    .then(
                                        if (!song.isFavorite) {
                                            Modifier.border(
                                                width = 1.8.dp,
                                                color = Color.White.copy(alpha = 0.82f),
                                                shape = CircleShape
                                            )
                                        } else {
                                            Modifier
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (song.isFavorite) Icons.Default.Check else Icons.Default.Add,
                                    contentDescription = if (song.isFavorite) strings.removeFromFavorites else strings.addToFavorites,
                                    tint = if (song.isFavorite) Color(0xFF0A0A0E) else Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Stream Preparation Progress (if resolving online audio)
                    val streamPrep = playerState.streamPreparationProgress
                    if (playerState.isBuffering && streamPrep != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color.White.copy(alpha = 0.08f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp)
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = playerState.streamPreparationStatus ?: strings.preparingStreamStatus,
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = Color.White.copy(alpha = 0.90f)
                                    )
                                    Text(
                                        text = "${(streamPrep * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.Bold
                                        ).tabularNums(),
                                        color = SpotifyGreen
                                    )
                                }
                                Spacer(modifier = Modifier.height(5.dp))
                                LinearProgressIndicator(
                                    progress = { streamPrep.coerceIn(0f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                        .clip(RoundedCornerShape(2.dp)),
                                    color = SpotifyGreen,
                                    trackColor = Color.White.copy(alpha = 0.16f)
                                )
                            }
                        }
                    }

                    // Sleek Thin Seekbar & Transport Row (always LTR)
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            NowPlayingSeekBarContainer(
                                songKey = song.id,
                                fallbackPositionMs = playerState.currentPositionMs,
                                playbackPositionMsFlow = playbackPositionMsFlow,
                                durationMs = playerState.durationMs,
                                onSeek = onSeek,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.White.copy(alpha = 0.24f),
                                thumbColor = Color.White,
                                timestampColor = Color.White.copy(alpha = 0.68f),
                                timestampStyle = MaterialTheme.typography.labelSmall,
                                testTagName = "now_playing_slider",
                                modifier = Modifier.fillMaxWidth()
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            // Transport Row: Shuffle | Previous | Play/Pause | Next | Repeat
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = onToggleShuffle,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("now_playing_shuffle")
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Icon(
                                            imageVector = Icons.Default.Shuffle,
                                            contentDescription = strings.nowPlayingShuffle,
                                            tint = if (playerState.isShuffle) SpotifyGreen else Color.White.copy(alpha = 0.72f),
                                            modifier = Modifier.size(24.dp)
                                        )
                                        if (playerState.isShuffle) {
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Box(
                                                modifier = Modifier
                                                    .size(4.dp)
                                                    .clip(CircleShape)
                                                    .background(SpotifyGreen)
                                            )
                                        }
                                    }
                                }

                                IconButton(
                                    onClick = onPrevious,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("now_playing_previous")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.SkipPrevious,
                                        contentDescription = strings.nowPlayingPrevious,
                                        tint = Color.White,
                                        modifier = Modifier.size(36.dp)
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .size(66.dp)
                                        .shadow(14.dp, CircleShape)
                                        .clip(CircleShape)
                                        .background(Color.White)
                                        .clickable(onClick = onTogglePlayPause)
                                        .testTag("now_playing_play_pause"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (playerState.isBuffering) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(30.dp),
                                            strokeWidth = 3.dp,
                                            color = DeepCanvas
                                        )
                                    } else {
                                        Icon(
                                            imageVector = if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                            contentDescription = if (playerState.isPlaying) strings.nowPlayingPause else strings.nowPlayingPlay,
                                            tint = DeepCanvas,
                                            modifier = Modifier.size(36.dp)
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = onNext,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("now_playing_next")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.SkipNext,
                                        contentDescription = strings.nowPlayingNext,
                                        tint = Color.White,
                                        modifier = Modifier.size(36.dp)
                                    )
                                }

                                val isRepeatActive = playerState.repeatMode != RepeatMode.OFF
                                IconButton(
                                    onClick = onToggleRepeat,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("now_playing_repeat")
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Icon(
                                            imageVector = if (playerState.repeatMode == RepeatMode.ONE) {
                                                Icons.Default.RepeatOne
                                            } else {
                                                Icons.Default.Repeat
                                            },
                                            contentDescription = strings.nowPlayingRepeat,
                                            tint = if (isRepeatActive) SpotifyGreen else Color.White.copy(alpha = 0.72f),
                                            modifier = Modifier.size(24.dp)
                                        )
                                        if (isRepeatActive) {
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Box(
                                                modifier = Modifier
                                                    .size(4.dp)
                                                    .clip(CircleShape)
                                                    .background(SpotifyGreen)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Bottom Utility Row: Devices (Active Output Name) | Audio FX | Sleep Timer | Share/Lyric | Queue
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        // Devices Pill showing live active Bluetooth / Wired / Speaker route name
                        Surface(
                            onClick = { onAudioOutputClick?.invoke() },
                            enabled = onAudioOutputClick != null,
                            shape = RoundedCornerShape(16.dp),
                            color = if (isExternalOutputActive) {
                                SpotifyGreen.copy(alpha = 0.14f)
                            } else {
                                Color.White.copy(alpha = 0.08f)
                            },
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .widthIn(min = 48.dp)
                                .height(48.dp)
                                .testTag("now_playing_audio_device_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = getDeviceIcon(currentAudioDevice?.type ?: AudioDeviceType.SPEAKER),
                                    contentDescription = activeDeviceLabel,
                                    tint = if (isExternalOutputActive) SpotifyGreen else Color.White.copy(alpha = 0.88f),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = activeDeviceLabel,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp
                                    ),
                                    color = if (isExternalOutputActive) SpotifyGreen else Color.White.copy(alpha = 0.88f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(6.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            val isFxActive = playerState.fxMode != AudioFxMode.NORMAL || playerState.bassClarityBoost
                            IconButton(
                                onClick = { showFxSheet = true },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("now_playing_fx_button")
                            ) {
                                Box(contentAlignment = Alignment.TopEnd) {
                                    Icon(
                                        imageVector = Icons.Default.Tune,
                                        contentDescription = copy.audioFxShort,
                                        tint = if (isFxActive) SpotifyGreen else Color.White.copy(alpha = 0.85f),
                                        modifier = Modifier.size(22.dp)
                                    )
                                    if (isFxActive) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(SpotifyGreen)
                                        )
                                    }
                                }
                            }

                            IconButton(
                                onClick = { showSleepTimerSheet = true },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("now_playing_sleep_timer_button")
                            ) {
                                Box(contentAlignment = Alignment.TopEnd) {
                                    Icon(
                                        imageVector = Icons.Default.Bedtime,
                                        contentDescription = copy.sleepTimerShort,
                                        tint = if (hasSleepTimer) SpotifyGreen else Color.White.copy(alpha = 0.85f),
                                        modifier = Modifier.size(21.dp)
                                    )
                                    if (hasSleepTimer) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(SpotifyGreen)
                                        )
                                    }
                                }
                            }

                            IconButton(
                                onClick = { onOpenLyricCard(song) },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("now_playing_lyric_card_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = copy.lyricCardShort,
                                    tint = Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(21.dp)
                                )
                            }

                            IconButton(
                                onClick = { showQueueSheet = true },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("now_playing_queue_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                                    contentDescription = copy.queueShort,
                                    tint = Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
            }

            // ==================== 3. SCROLLABLE "ABOUT THE ARTIST" CARD ====================
            if (!ArtistNormalizer.isUnknownArtist(song.artist)) {
                AboutArtistSectionCard(
                    artistName = displayArtist,
                    bannerUri = artistSpotlight?.avatarUrl ?: coverUri,
                    subscriberCountText = artistSpotlight?.subscriberCountText,
                    bioSnippet = artistSpotlight?.descriptionSnippet,
                    isVerified = artistSpotlight?.isVerified == true,
                    librarySongCount = artistLibrarySongCount,
                    isFollowed = isArtistFollowed,
                    isBioExpanded = isBioExpanded,
                    accentColor = SpotifyGreen,
                    aboutTitle = copy.aboutArtistTitle,
                    subscribersSuffix = copy.subscribersSuffix,
                    libraryCountLabel = copy.libraryTracksByArtist(artistLibrarySongCount),
                    followLabel = strings.followBtn,
                    followingLabel = strings.followingBtn,
                    seeMoreLabel = copy.seeMoreLabel,
                    seeLessLabel = copy.seeLessLabel,
                    onToggleBioExpand = { isBioExpanded = !isBioExpanded },
                    onToggleFollow = { onToggleFollowArtist(displayArtist) },
                    onCardClick = { onOpenArtistProfile(displayArtist, artistSpotlight?.avatarUrl ?: coverUri ?: "") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }

            Spacer(
                modifier = Modifier
                    .height(24.dp)
                    .navigationBarsPadding()
            )
        }

        // ==================== BOTTOM SHEETS ====================
        if (showFxSheet) {
            AudioFxBottomSheet(
                currentFxMode = playerState.fxMode,
                reverbIntensity = playerState.reverbIntensity,
                crossfadeSeconds = playerState.crossfadeSeconds,
                accentColor = animatedAccent,
                language = language,
                onSelectFxMode = onSelectFxMode,
                onReverbIntensityChange = onReverbIntensityChange,
                onCrossfadeChange = onCrossfadeChange,
                onDismiss = { showFxSheet = false },
                bassClarityBoost = playerState.bassClarityBoost,
                onToggleBassClarity = onToggleBassClarity
            )
        }

        if (showSleepTimerSheet) {
            SleepTimerBottomSheet(
                remainingMs = sleepTimerRemainingMs,
                isEndOfTrack = sleepTimerEndOfTrack,
                language = language,
                onSelectMinutes = { min ->
                    onSetSleepTimerMinutes(min)
                    showSleepTimerSheet = false
                },
                onSelectEndOfTrack = {
                    onSetSleepTimerEndOfTrack()
                    showSleepTimerSheet = false
                },
                onDismiss = { showSleepTimerSheet = false }
            )
        }

        if (showQueueSheet) {
            ModalBottomSheet(
                onDismissRequest = { showQueueSheet = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = Color.White
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = strings.playbackQueueTitle,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(380.dp)
                    ) {
                        itemsIndexed(
                            items = playerState.queue,
                            key = { index, queueSong -> "q_${index}_${queueSong.id}" },
                            contentType = { _, _ -> "queue_song" }
                        ) { index, queueSong ->
                            val isItemPlaying = queueSong.id == song.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isItemPlaying) SpotifyGreen.copy(alpha = 0.16f)
                                        else Color.Transparent
                                    )
                                    .clickable {
                                        onSelectQueueSong(queueSong)
                                        showQueueSheet = false
                                    }
                                    .padding(vertical = 8.dp, horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${index + 1}",
                                    style = MaterialTheme.typography.labelMedium.tabularNums(),
                                    color = if (isItemPlaying) SpotifyGreen else Color.White.copy(alpha = 0.5f),
                                    modifier = Modifier.width(26.dp)
                                )

                                SongArtwork(
                                    coverUri = queueSong.coverUri ?: queueSong.artworkUrl,
                                    songId = queueSong.id,
                                    size = 42.dp,
                                    shapeRadius = 8.dp
                                )

                                Spacer(modifier = Modifier.width(12.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = queueSong.title,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = if (isItemPlaying) FontWeight.Bold else FontWeight.SemiBold
                                        ),
                                        color = if (isItemPlaying) SpotifyGreen else Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (ArtistNormalizer.isUnknownArtist(queueSong.artist)) strings.unknownArtist else queueSong.artist,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Text(
                                    text = formatDuration(queueSong.durationMs),
                                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FullBleedArtworkCanvas(
    coverUri: String?,
    primaryGlow: Color,
    secondaryGlow: Color,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val resolvedModel: Any? = remember(coverUri) {
        when {
            coverUri.isNullOrBlank() -> null
            coverUri.startsWith("http", true) || coverUri.startsWith("content://", true) -> coverUri
            else -> {
                val f = File(coverUri.removePrefix("file://"))
                if (f.exists()) f else null
            }
        }
    }

    Box(
        modifier = modifier.background(
            Brush.linearGradient(
                colors = listOf(primaryGlow, secondaryGlow, DeepCanvas)
            )
        )
    ) {
        if (resolvedModel != null) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(resolvedModel)
                    .crossfade(true)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun AboutArtistSectionCard(
    artistName: String,
    bannerUri: String?,
    subscriberCountText: String?,
    bioSnippet: String?,
    isVerified: Boolean,
    librarySongCount: Int,
    isFollowed: Boolean,
    isBioExpanded: Boolean,
    accentColor: Color,
    aboutTitle: String,
    subscribersSuffix: String,
    libraryCountLabel: String,
    followLabel: String,
    followingLabel: String,
    seeMoreLabel: String,
    seeLessLabel: String,
    onToggleBioExpand: () -> Unit,
    onToggleFollow: () -> Unit,
    onCardClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    Surface(
        onClick = onCardClick,
        modifier = modifier
            .animateContentSize()
            .testTag("about_artist_card"),
        shape = RoundedCornerShape(20.dp),
        color = AboutCardSurface
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Artist Banner Photo Header with Overlaid "About the artist" label
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF282832), AboutCardSurface)
                        )
                    )
            ) {
                if (!bannerUri.isNullOrBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(bannerUri)
                            .crossfade(true)
                            .build(),
                        contentDescription = artistName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.Black.copy(alpha = 0.56f),
                                    0.45f to Color.Transparent,
                                    1.0f to AboutCardSurface.copy(alpha = 0.85f)
                                )
                            )
                        )
                )

                Text(
                    text = aboutTitle,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    ),
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(horizontal = 18.dp, vertical = 16.dp)
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = artistName,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 21.sp
                                ),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (isVerified) {
                                Icon(
                                    imageVector = Icons.Default.Verified,
                                    contentDescription = null,
                                    tint = Color(0xFF38BDF8),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        val metaSubtitle = when {
                            !subscriberCountText.isNullOrBlank() -> "$subscriberCountText $subscribersSuffix"
                            librarySongCount > 0 -> libraryCountLabel
                            else -> null
                        }
                        if (metaSubtitle != null) {
                            Text(
                                text = metaSubtitle,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = Color.White.copy(alpha = 0.68f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Surface(
                        onClick = onToggleFollow,
                        shape = RoundedCornerShape(22.dp),
                        color = if (isFollowed) Color.Transparent else accentColor.copy(alpha = 0.16f),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isFollowed) Color.White.copy(alpha = 0.48f) else accentColor
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("now_playing_follow_artist")
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isFollowed) followingLabel else followLabel,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                }

                if (!bioSnippet.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = bioSnippet,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 13.sp,
                            lineHeight = 20.sp
                        ),
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = if (isBioExpanded) Int.MAX_VALUE else 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (bioSnippet.length > 90) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (isBioExpanded) "... $seeLessLabel" else "... $seeMoreLabel",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onToggleBioExpand)
                                .padding(vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SleepTimerBottomSheet(
    remainingMs: Long?,
    isEndOfTrack: Boolean,
    language: AppLanguage,
    onSelectMinutes: (Int) -> Unit,
    onSelectEndOfTrack: () -> Unit,
    onDismiss: () -> Unit
) {
    val copy = rememberUpgradeCopy(language)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = Color.White,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .testTag("sleep_timer_sheet"),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Bedtime,
                        contentDescription = null,
                        tint = SpotifyGreen
                    )
                    Text(
                        text = copy.sleepTimerSheetTitle,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White
                    )
                }

                if (remainingMs != null && remainingMs > 0L) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = SpotifyGreen.copy(alpha = 0.20f)
                    ) {
                        Text(
                            text = formatDuration(remainingMs),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold).tabularNums(),
                            color = SpotifyGreen,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            val presetMinutes = listOf(5, 15, 30, 45, 60)
            presetMinutes.forEach { mins ->
                Surface(
                    onClick = { onSelectMinutes(mins) },
                    shape = RoundedCornerShape(14.dp),
                    color = Color.White.copy(alpha = 0.05f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text(
                            text = copy.sleepTimerMinutesValue(mins),
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                            color = Color.White
                        )
                    }
                }
            }

            Surface(
                onClick = onSelectEndOfTrack,
                shape = RoundedCornerShape(14.dp),
                color = if (isEndOfTrack) SpotifyGreen.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.05f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = copy.sleepTimerEndOfTrack,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        color = if (isEndOfTrack) SpotifyGreen else Color.White
                    )
                    if (isEndOfTrack) {
                        Icon(Icons.Default.Check, contentDescription = null, tint = SpotifyGreen, modifier = Modifier.size(18.dp))
                    }
                }
            }

            if (isEndOfTrack || (remainingMs != null && remainingMs > 0L)) {
                Surface(
                    onClick = { onSelectMinutes(0) },
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFEF4444).copy(alpha = 0.14f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = null, tint = Color(0xFFF87171), modifier = Modifier.size(18.dp))
                        Text(
                            text = copy.sleepTimerOff,
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                            color = Color(0xFFF87171)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NowPlayingSeekBarContainer(
    songKey: Any,
    fallbackPositionMs: Long,
    playbackPositionMsFlow: StateFlow<Long>?,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    activeTrackColor: Color,
    inactiveTrackColor: Color,
    thumbColor: Color,
    timestampColor: Color,
    timestampStyle: androidx.compose.ui.text.TextStyle,
    testTagName: String,
    modifier: Modifier = Modifier
) {
    val currentPositionMs = playbackPositionMsFlow?.collectAsStateWithLifecycle()?.value ?: fallbackPositionMs
    TunifySeekBar(
        songKey = songKey,
        currentPositionMs = currentPositionMs,
        durationMs = durationMs,
        onSeek = onSeek,
        activeTrackColor = activeTrackColor,
        inactiveTrackColor = inactiveTrackColor,
        thumbColor = thumbColor,
        timestampColor = timestampColor,
        timestampStyle = timestampStyle,
        testTagName = testTagName,
        modifier = modifier
    )
}

@Composable
private fun NowPlayingSynchronizedLyricsContainer(
    lyricsState: LyricsState,
    fallbackPositionMs: Long,
    playbackPositionMsFlow: StateFlow<Long>?,
    onSeek: (Long) -> Unit,
    onRetry: () -> Unit,
    onCustomSearch: ((String) -> Unit)?,
    onSearchCandidates: (suspend (String) -> List<LyricsCandidate>)?,
    onApplyCandidate: ((LyricsCandidate) -> Unit)?,
    onSaveCustomLyrics: ((String) -> Unit)?,
    onImportLyricsFromUrl: ((String) -> Unit)?,
    onClearLyrics: (() -> Unit)?,
    onOpenFullScreen: (() -> Unit)?,
    palette: AmbientPalette? = null,
    coverUri: String? = null,
    useBlurredArtworkBackdrop: Boolean = false,
    modifier: Modifier = Modifier
) {
    val currentPositionMs = playbackPositionMsFlow?.collectAsStateWithLifecycle()?.value ?: fallbackPositionMs
    SynchronizedLyricsView(
        lyricsState = lyricsState,
        currentPositionMs = currentPositionMs,
        onSeek = onSeek,
        onRetry = onRetry,
        onCustomSearch = onCustomSearch,
        onSearchCandidates = onSearchCandidates,
        onApplyCandidate = onApplyCandidate,
        onSaveCustomLyrics = onSaveCustomLyrics,
        onImportLyricsFromUrl = onImportLyricsFromUrl,
        onClearLyrics = onClearLyrics,
        onOpenFullScreen = onOpenFullScreen,
        palette = palette,
        coverUri = coverUri,
        useBlurredArtworkBackdrop = useBlurredArtworkBackdrop,
        modifier = modifier
    )
}
