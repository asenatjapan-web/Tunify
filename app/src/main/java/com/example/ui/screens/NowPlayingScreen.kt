package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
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
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    modifier: Modifier = Modifier
) {
    val strings = appStrings()
    val language: AppLanguage = LocalAppLanguage.current
    val copy = rememberUpgradeCopy(language)
    val song = playerState.currentSong ?: return

    val displayTitle = remember(song.title) {
        song.title.trim().ifBlank { "Tunify" }
    }
    val displayArtist = remember(song.artist, strings.unknownArtist) {
        if (ArtistNormalizer.isUnknownArtist(song.artist)) strings.unknownArtist
        else song.artist.trim()
    }

    val resolvedPalette = palette ?: remember(song.id, song.title) {
        ColorExtractor.deterministicPalette(song.title)
    }

    // Smooth 900ms Dynamic Cover-Art Ambient Glow transitions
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
    var showTopOptionsMenu by remember { mutableStateOf(false) }
    var showLyricsView by remember { mutableStateOf(false) }
    var isFullScreenLyrics by remember { mutableStateOf(false) }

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
            modifier = modifier
        )
        return
    }

    val deepBackdrop = MaterialTheme.colorScheme.background
    val ambientGradient = Brush.verticalGradient(
        colorStops = arrayOf(
            0.0f to animatedPrimaryGlow.copy(alpha = 0.36f),
            0.28f to animatedSecondaryGlow.copy(alpha = 0.16f),
            0.56f to deepBackdrop,
            1.0f to deepBackdrop
        )
    )
    val softAtmosphericRadial = Brush.radialGradient(
        colors = listOf(
            animatedPrimaryGlow.copy(alpha = 0.18f),
            Color.Transparent
        ),
        radius = 950f
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(deepBackdrop)
            .background(ambientGradient)
            .background(softAtmosphericRadial)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("now_playing_screen")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 1. Authentic Spotify Top Bar: Collapse arrow (v), compact source subtitle, and ... options button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 10.dp),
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
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = strings.playingFromLibrary,
                        style = MaterialTheme.typography.labelSmall.copy(
                            letterSpacing = if (LocalAppLanguage.current == AppLanguage.ARABIC) 0.sp else 0.8.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.sp
                        ),
                        color = Color.White.copy(alpha = 0.68f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = song.album.ifBlank { "Tunify" },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.5.sp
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
                                        color = if (isArtistFollowed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (isArtistFollowed) Icons.Default.Check else Icons.Default.PersonAdd,
                                        contentDescription = null,
                                        tint = if (isArtistFollowed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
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
                                text = { Text(currentAudioDevice?.name?.substringBefore(" (") ?: strings.audioOutputTitle) },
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

            // Subtle Segmented Switch for Cover Art / Synced Lyrics
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.Black.copy(alpha = 0.28f),
                modifier = Modifier.padding(bottom = 12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = { showLyricsView = false },
                        shape = RoundedCornerShape(16.dp),
                        color = if (!showLyricsView) Color.White.copy(alpha = 0.18f) else Color.Transparent,
                        modifier = Modifier.testTag("now_playing_tab_cover")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.MusicNote,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = if (!showLyricsView) Color.White else Color.White.copy(alpha = 0.62f)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = strings.nowPlayingArtworkTab,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (!showLyricsView) Color.White else Color.White.copy(alpha = 0.62f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(4.dp))

                    Surface(
                        onClick = { showLyricsView = true },
                        shape = RoundedCornerShape(16.dp),
                        color = if (showLyricsView) Color.White.copy(alpha = 0.18f) else Color.Transparent,
                        modifier = Modifier.testTag("now_playing_toggle_lyrics")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = if (showLyricsView) Color.White else Color.White.copy(alpha = 0.62f)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = strings.nowPlayingLyricsTab,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (showLyricsView) Color.White else Color.White.copy(alpha = 0.62f)
                            )
                        }
                    }

                    if (showLyricsView) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            onClick = { isFullScreenLyrics = true },
                            shape = RoundedCornerShape(16.dp),
                            color = animatedAccent,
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
                                    tint = Color.Black
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = strings.fullscreenBtn,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = Color.Black
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.weight(0.25f))

            // 2. Large Rounded High-Res Album Cover or Synced Lyrics
            val artworkScale by animateFloatAsState(
                targetValue = if (playerState.isPlaying) 1.0f else 0.94f,
                animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
                label = "artworkScale"
            )
            val centerContainerHeight by animateDpAsState(
                targetValue = if (showLyricsView) 340.dp else 312.dp,
                animationSpec = tween(durationMillis = 350, easing = FastOutSlowInEasing),
                label = "centerContainerHeight"
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .height(centerContainerHeight)
                    .scale(artworkScale)
                    .shadow(28.dp, RoundedCornerShape(20.dp))
                    .clip(RoundedCornerShape(20.dp))
                    .testTag("now_playing_center_container"),
                contentAlignment = Alignment.Center
            ) {
                if (showLyricsView) {
                    SynchronizedLyricsView(
                        lyricsState = lyricsState,
                        currentPositionMs = playerState.currentPositionMs,
                        onSeek = onSeek,
                        onRetry = onRetryLyrics,
                        onCustomSearch = onCustomSearchLyrics,
                        onSearchCandidates = onSearchCandidates,
                        onApplyCandidate = onApplyCandidate,
                        onSaveCustomLyrics = onSaveCustomLyrics,
                        onImportLyricsFromUrl = onImportLyricsFromUrl,
                        onClearLyrics = onClearLyrics,
                        onOpenFullScreen = { isFullScreenLyrics = true },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    SongArtwork(
                        coverUri = song.coverUri ?: song.artworkUrl,
                        songId = song.id,
                        size = 320.dp,
                        shapeRadius = 20.dp,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Spacer(modifier = Modifier.weight(0.55f))

            // 3. Track Title + Normalized Artist Name + compact Follow & Heart icons
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 22.sp
                        ),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = displayArtist,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            onClick = { onToggleFollowArtist(displayArtist) },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isArtistFollowed) {
                                Color.White.copy(alpha = 0.16f)
                            } else {
                                animatedAccent.copy(alpha = 0.24f)
                            },
                            modifier = Modifier
                                .height(26.dp)
                                .testTag("now_playing_follow_artist")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (isArtistFollowed) Icons.Default.Check else Icons.Default.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(12.dp),
                                    tint = Color.White
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (isArtistFollowed) strings.followingBtn else strings.followBtn,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }

                IconButton(
                    onClick = { onToggleFavorite(song) },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("now_playing_favorite")
                ) {
                    Icon(
                        imageVector = if (song.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = if (song.isFavorite) strings.removeFromFavorites else strings.addToFavorites,
                        tint = if (song.isFavorite) Color(0xFFF43F5E) else Color.White.copy(alpha = 0.78f),
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Stream Preparation Progress (ONLY shown when genuinely resolving an online stream)
            val streamPrep = playerState.streamPreparationProgress
            if (playerState.isBuffering && streamPrep != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White.copy(alpha = 0.08f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = playerState.streamPreparationStatus ?: strings.preparingStreamStatus,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White.copy(alpha = 0.88f)
                            )
                            Text(
                                text = "${(streamPrep * 100).toInt()}%",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Bold
                                ).tabularNums(),
                                color = animatedAccent
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { streamPrep.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp)),
                            color = animatedAccent,
                            trackColor = Color.White.copy(alpha = 0.14f)
                        )
                    }
                }
            }

            // 4. Full-width Smooth Seek Bar with instant tap & drag scrubbing
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    TunifySeekBar(
                        songKey = song.id,
                        currentPositionMs = playerState.currentPositionMs,
                        durationMs = playerState.durationMs,
                        onSeek = onSeek,
                        activeTrackColor = animatedAccent,
                        inactiveTrackColor = Color.White.copy(alpha = 0.22f),
                        thumbColor = Color.White,
                        timestampColor = Color.White.copy(alpha = 0.68f),
                        timestampStyle = MaterialTheme.typography.labelMedium,
                        testTagName = "now_playing_slider",
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    // 5. Main Transport Row: Shuffle, Previous, Circular Play/Pause, Next, Repeat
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
                            Icon(
                                imageVector = Icons.Default.Shuffle,
                                contentDescription = strings.nowPlayingShuffle,
                                tint = if (playerState.isShuffle) animatedAccent else Color.White.copy(alpha = 0.68f),
                                modifier = Modifier.size(24.dp)
                            )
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

                        // Spotify-authentic Prominent White Circular Play / Pause Button
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .shadow(12.dp, CircleShape)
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
                                    color = Color(0xFF121212)
                                )
                            } else {
                                Icon(
                                    imageVector = if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (playerState.isPlaying) strings.nowPlayingPause else strings.nowPlayingPlay,
                                    tint = Color(0xFF121212),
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

                        IconButton(
                            onClick = onToggleRepeat,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("now_playing_repeat")
                        ) {
                            val repeatIcon = when (playerState.repeatMode) {
                                RepeatMode.ONE -> Icons.Default.RepeatOne
                                else -> Icons.Default.Repeat
                            }
                            val isRepeatActive = playerState.repeatMode != RepeatMode.OFF
                            Icon(
                                imageVector = repeatIcon,
                                contentDescription = strings.nowPlayingRepeat,
                                tint = if (isRepeatActive) animatedAccent else Color.White.copy(alpha = 0.68f),
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            // 6. Spacious Bottom Icon Toolbar (ZERO clipped or overlapping pill buttons!)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val isFxActive = playerState.fxMode != AudioFxMode.NORMAL

                ToolbarActionItem(
                    icon = Icons.Default.Tune,
                    label = copy.audioFxShort,
                    isActive = isFxActive,
                    accentColor = animatedAccent,
                    onClick = { showFxSheet = true },
                    testTag = "now_playing_fx_button"
                )

                ToolbarActionItem(
                    icon = Icons.Default.AutoAwesome,
                    label = copy.lyricCardShort,
                    isActive = false,
                    accentColor = animatedAccent,
                    onClick = { onOpenLyricCard(song) },
                    testTag = "now_playing_lyric_card_button"
                )

                ToolbarActionItem(
                    icon = Icons.Default.PictureInPictureAlt,
                    label = copy.floatingWidgetShort,
                    isActive = isFloatingWidgetActive,
                    accentColor = animatedAccent,
                    onClick = onToggleFloatingWidget,
                    testTag = "now_playing_widget_button"
                )

                if (onAudioOutputClick != null) {
                    ToolbarActionItem(
                        icon = getDeviceIcon(currentAudioDevice?.type ?: AudioDeviceType.SPEAKER),
                        label = copy.outputShort,
                        isActive = currentAudioDevice != null && currentAudioDevice.type != AudioDeviceType.SPEAKER,
                        accentColor = animatedAccent,
                        onClick = onAudioOutputClick,
                        testTag = "now_playing_audio_device_button"
                    )
                }

                ToolbarActionItem(
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    label = copy.queueShort,
                    isActive = false,
                    accentColor = animatedAccent,
                    onClick = { showQueueSheet = true },
                    testTag = "now_playing_queue_button"
                )
            }

            Spacer(modifier = Modifier.weight(0.25f))
        }

        // Spotify-Style Audio FX & Crossfade Bottom Sheet Drawer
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
                onDismiss = { showFxSheet = false }
            )
        }

        // Queue Bottom Sheet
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
                        itemsIndexed(playerState.queue) { index, queueSong ->
                            val isItemPlaying = queueSong.id == song.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isItemPlaying) animatedAccent.copy(alpha = 0.16f)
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
                                    color = if (isItemPlaying) animatedAccent else Color.White.copy(alpha = 0.5f),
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
                                        color = if (isItemPlaying) animatedAccent else Color.White,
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
private fun ToolbarActionItem(
    icon: ImageVector,
    label: String,
    isActive: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    testTag: String
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag(testTag)
    ) {
        Box(
            modifier = Modifier.size(28.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (isActive) accentColor else Color.White.copy(alpha = 0.78f),
                modifier = Modifier.size(22.dp)
            )
            if (isActive) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )
            }
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label,
            color = if (isActive) accentColor else Color.White.copy(alpha = 0.64f),
            fontSize = 10.sp,
            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
