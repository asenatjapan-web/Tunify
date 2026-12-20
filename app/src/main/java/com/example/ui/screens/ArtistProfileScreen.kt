package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.download.AudioDownloadManager
import com.example.model.DownloadStatus
import com.example.model.DownloadTask
import com.example.model.PlayerState
import com.example.model.Song
import com.example.model.YouTubeSearchResult
import com.example.ui.theme.tabularNums
import com.example.util.ArtistNormalizer
import com.example.util.LocalAppLanguage
import com.example.util.appStrings
import com.example.util.rememberSocialUpdateCopy
import com.example.viewmodel.MusicViewModel

@Composable
fun ArtistProfileScreen(
    state: MusicViewModel.ArtistProfileUiState,
    allSongs: List<Song>,
    playerState: PlayerState,
    downloadTasks: Map<String, DownloadTask>,
    isFollowed: Boolean,
    onBack: () -> Unit,
    onToggleFollow: () -> Unit,
    onPlayTopTracks: () -> Unit,
    onShufflePlay: () -> Unit,
    onPlayTrack: (track: YouTubeSearchResult, queueTracks: List<YouTubeSearchResult>, index: Int) -> Unit,
    onPlayLocalSong: (song: Song, queue: List<Song>) -> Unit,
    onDownloadTrack: (YouTubeSearchResult) -> Unit,
    onToggleFavoriteTrack: (YouTubeSearchResult) -> Unit,
    onAddTrackToPlaylist: (YouTubeSearchResult) -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val language = LocalAppLanguage.current
    val copy = rememberSocialUpdateCopy(language)
    val strings = appStrings()
    val context = LocalContext.current

    val primaryAccent = MaterialTheme.colorScheme.primary
    val canvasBackground = MaterialTheme.colorScheme.background

    var heroImageFailed by remember(state.avatarUrl) { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(canvasBackground)
            .testTag("artist_profile_screen")
    ) {
        val heroHeight = (maxHeight * 0.40f).coerceIn(260.dp, 380.dp)

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(bottom = 128.dp)
        ) {
            // 1. Full-Bleed 40vh Hero Header
            item(key = "artist_hero") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(heroHeight)
                ) {
                    if (state.avatarUrl.isNotBlank() && !heroImageFailed) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(state.avatarUrl)
                                .crossfade(true)
                                .build(),
                            contentDescription = state.artistName,
                            contentScale = ContentScale.Crop,
                            onError = { heroImageFailed = true },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            primaryAccent.copy(alpha = 0.65f),
                                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f),
                                            canvasBackground
                                        )
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = state.artistName.trim().take(1).uppercase().ifBlank { "♪" },
                                fontSize = 84.sp,
                                fontWeight = FontWeight.Black,
                                color = Color.White.copy(alpha = 0.25f)
                            )
                        }
                    }

                    // Bottom-to-top dark scrim gradient
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to Color.Black.copy(alpha = 0.42f),
                                        0.38f to Color.Transparent,
                                        0.78f to canvasBackground.copy(alpha = 0.80f),
                                        1.0f to canvasBackground
                                    )
                                )
                            )
                    )

                    // Top Back Button
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .statusBarsPadding()
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f))
                            .testTag("artist_profile_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = strings.back,
                            tint = Color.White
                        )
                    }

                    // Overlaid Artist Name, Verified Badge & Subscriber / Listener Stats
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp)
                    ) {
                        if (state.isVerified) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Verified,
                                    contentDescription = copy.artistProfileVerifiedLabel,
                                    tint = Color(0xFF38BDF8),
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = copy.artistProfileVerifiedLabel,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White.copy(alpha = 0.90f)
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                        }

                        Text(
                            text = state.artistName,
                            style = MaterialTheme.typography.headlineLarge.copy(
                                fontWeight = FontWeight.Black,
                                fontSize = 32.sp,
                                lineHeight = 36.sp
                            ),
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("artist_profile_name")
                        )

                        val metaLine = when {
                            !state.subscriberCountText.isNullOrBlank() -> state.subscriberCountText
                            state.localSongs.isNotEmpty() -> copy.artistLocalTracksMeta(state.localSongs.size)
                            else -> null
                        }
                        if (!metaLine.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = metaLine,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = Color.White.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // 2. Spotify Action Row (Follow Pill + Shuffle + Prominent Circular Play Button)
            item(key = "artist_actions") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onToggleFollow,
                        shape = RoundedCornerShape(24.dp),
                        border = BorderStroke(
                            width = 1.2.dp,
                            color = if (isFollowed) primaryAccent else Color.White.copy(alpha = 0.55f)
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (isFollowed) primaryAccent.copy(alpha = 0.16f) else Color.Transparent,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("artist_profile_follow_btn")
                    ) {
                        Icon(
                            imageVector = if (isFollowed) Icons.Default.Check else Icons.Default.PersonAdd,
                            contentDescription = null,
                            tint = if (isFollowed) primaryAccent else Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isFollowed) strings.followingBtn else strings.followBtn,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = if (isFollowed) primaryAccent else Color.White
                        )
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    val hasPlayable = state.popularTracks.isNotEmpty() || state.localSongs.isNotEmpty()

                    IconButton(
                        onClick = onShufflePlay,
                        enabled = hasPlayable,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("artist_profile_shuffle_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shuffle,
                            contentDescription = copy.artistActionShuffle,
                            tint = if (playerState.isShuffle) primaryAccent else Color.White.copy(alpha = 0.80f),
                            modifier = Modifier.size(26.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .shadow(12.dp, CircleShape)
                            .clip(CircleShape)
                            .background(if (hasPlayable) primaryAccent else primaryAccent.copy(alpha = 0.45f))
                            .clickable(enabled = hasPlayable, onClick = onPlayTopTracks)
                            .testTag("artist_profile_play_btn"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = copy.artistActionPlay,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
            }

            // 3. Latest Release Highlight Card ("Listen to the new track / استمع لأحدث إصدار")
            state.latestSingle?.let { latestTrack ->
                item(key = "artist_latest_single") {
                    val queueSource = if (state.latestReleases.isNotEmpty()) state.latestReleases else listOf(latestTrack)
                    Card(
                        onClick = { onPlayTrack(latestTrack, queueSource, 0) },
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f)
                        ),
                        border = BorderStroke(1.dp, primaryAccent.copy(alpha = 0.36f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 6.dp)
                            .testTag("artist_latest_release_card")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(64.dp)
                            ) {
                                if (latestTrack.thumbnailUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(context)
                                            .data(latestTrack.thumbnailUrl)
                                            .crossfade(true)
                                            .build(),
                                        contentDescription = latestTrack.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.MusicNote,
                                        contentDescription = null,
                                        tint = primaryAccent,
                                        modifier = Modifier.padding(16.dp)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = primaryAccent.copy(alpha = 0.18f)
                                ) {
                                    Text(
                                        text = copy.artistLatestBadge,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.ExtraBold),
                                        color = primaryAccent,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = copy.artistLatestReleaseBanner,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.68f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = latestTrack.title,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(primaryAccent),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = copy.artistActionPlay,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Loading state while fetching remote tracks
            if (state.isLoading && state.popularTracks.isEmpty() && state.latestReleases.isEmpty()) {
                item(key = "artist_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(
                                color = primaryAccent,
                                modifier = Modifier.size(32.dp),
                                strokeWidth = 2.8.dp
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = copy.artistLoadingReleases,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // 4. "Popular / الأكثر شهرة" Numbered Section
            if (state.popularTracks.isNotEmpty()) {
                item(key = "header_popular") {
                    Text(
                        text = copy.artistPopularTitle,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                        color = Color.White,
                        modifier = Modifier
                            .padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 8.dp)
                            .testTag("artist_popular_header")
                    )
                }

                itemsIndexed(
                    items = state.popularTracks.take(10),
                    key = { idx, t -> "pop_${idx}_${t.id.ifBlank { t.url }}" }
                ) { index, track ->
                    ArtistTrackListItem(
                        track = track,
                        rankNumber = index + 1,
                        artistFallback = state.artistName,
                        allSongs = allSongs,
                        playerState = playerState,
                        downloadTasks = downloadTasks,
                        onPlay = { onPlayTrack(track, state.popularTracks, index) },
                        onDownload = { onDownloadTrack(track) },
                        onToggleFavorite = { onToggleFavoriteTrack(track) },
                        onAddToPlaylist = { onAddTrackToPlaylist(track) },
                        modifier = Modifier.testTag("artist_popular_track_${index + 1}")
                    )
                }
            }

            // 5. "Latest Releases / أحدث الأغاني" Section
            if (state.latestReleases.isNotEmpty()) {
                item(key = "header_latest") {
                    Text(
                        text = copy.artistLatestReleasesTitle,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                        color = Color.White,
                        modifier = Modifier
                            .padding(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 8.dp)
                            .testTag("artist_latest_header")
                    )
                }

                itemsIndexed(
                    items = state.latestReleases.take(12),
                    key = { idx, t -> "rel_${idx}_${t.id.ifBlank { t.url }}" }
                ) { index, track ->
                    ArtistTrackListItem(
                        track = track,
                        rankNumber = null,
                        artistFallback = state.artistName,
                        allSongs = allSongs,
                        playerState = playerState,
                        downloadTasks = downloadTasks,
                        onPlay = { onPlayTrack(track, state.latestReleases, index) },
                        onDownload = { onDownloadTrack(track) },
                        onToggleFavorite = { onToggleFavoriteTrack(track) },
                        onAddToPlaylist = { onAddTrackToPlaylist(track) },
                        modifier = Modifier.testTag("artist_latest_track_${index + 1}")
                    )
                }
            }

            // Fallback: Local Library Tracks if offline or no remote results
            if (!state.isLoading && state.popularTracks.isEmpty() && state.latestReleases.isEmpty()) {
                if (state.localSongs.isNotEmpty()) {
                    item(key = "header_local_fallback") {
                        Text(
                            text = copy.artistPopularTitle,
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                            color = Color.White,
                            modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 8.dp)
                        )
                    }
                    itemsIndexed(
                        items = state.localSongs,
                        key = { idx, s -> "loc_${idx}_${s.id}" }
                    ) { index, song ->
                        Surface(
                            onClick = { onPlayLocalSong(song, state.localSongs) },
                            color = Color.Transparent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 2.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${index + 1}",
                                    style = MaterialTheme.typography.labelLarge.tabularNums().copy(
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = if (playerState.currentSong?.id == song.id) primaryAccent else Color.White.copy(alpha = 0.65f),
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.width(28.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = song.title,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                        color = if (playerState.currentSong?.id == song.id) primaryAccent else Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = song.artist,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                } else {
                    item(key = "artist_empty") {
                        Text(
                            text = copy.artistNoTracksFound,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 28.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistTrackListItem(
    track: YouTubeSearchResult,
    rankNumber: Int?,
    artistFallback: String,
    allSongs: List<Song>,
    playerState: PlayerState,
    downloadTasks: Map<String, DownloadTask>,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = appStrings()
    val context = LocalContext.current
    var showMenu by remember { mutableStateOf(false) }

    val itemYtId = remember(track.url) { AudioDownloadManager.extractYouTubeId(track.url) }
    val matchingSong = remember(track.url, track.title, artistFallback, allSongs, itemYtId) {
        allSongs.firstOrNull { s ->
            itemYtId != null && AudioDownloadManager.extractYouTubeId(s.sourceUrl) == itemYtId
        } ?: allSongs.firstOrNull { s ->
            AudioDownloadManager.isSameTitle(s.title, track.title) &&
                ArtistNormalizer.isSameArtist(s.artist, track.artist.ifBlank { artistFallback })
        }
    }

    val activeTask = downloadTasks.values.firstOrNull { task ->
        val taskYtId = AudioDownloadManager.extractYouTubeId(task.url)
        (itemYtId != null && taskYtId == itemYtId) || task.url.equals(track.url, ignoreCase = true)
    }
    val isDownloading = activeTask?.status == DownloadStatus.DOWNLOADING
    val isDownloaded = matchingSong?.isDownloaded == true || activeTask?.status == DownloadStatus.COMPLETED
    val isFavorite = matchingSong?.isFavorite == true

    val isPlayingThis = remember(playerState.currentSong, track.url, itemYtId) {
        val cur = playerState.currentSong ?: return@remember false
        val curYtId = AudioDownloadManager.extractYouTubeId(cur.sourceUrl)
        (itemYtId != null && curYtId == itemYtId) ||
            cur.sourceUrl == track.url ||
            (AudioDownloadManager.isSameTitle(cur.title, track.title) &&
                ArtistNormalizer.isSameArtist(cur.artist, track.artist.ifBlank { artistFallback }))
    }

    val primaryAccent = MaterialTheme.colorScheme.primary

    Surface(
        onClick = onPlay,
        shape = RoundedCornerShape(14.dp),
        color = if (isPlayingThis) primaryAccent.copy(alpha = 0.14f) else Color.Transparent,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (rankNumber != null) {
                Text(
                    text = rankNumber.toString(),
                    style = MaterialTheme.typography.titleSmall.tabularNums().copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = if (isPlayingThis) primaryAccent else Color.White.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(26.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(if (rankNumber != null) 48.dp else 54.dp)
            ) {
                if (track.thumbnailUrl.isNotBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(track.thumbnailUrl)
                            .crossfade(true)
                            .build(),
                        contentDescription = track.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = primaryAccent,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                    color = if (isPlayingThis) primaryAccent else Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                val metaText = buildList {
                    val art = track.artist.trim().ifBlank { artistFallback }
                    if (art.isNotBlank()) add(art)
                    if (track.duration.isNotBlank()) add(track.duration)
                }.joinToString(" • ")
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.bodySmall.tabularNums(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = if (isFavorite) strings.removeFromFavorites else strings.addToFavorites,
                    tint = if (isFavorite) Color(0xFFF43F5E) else Color.White.copy(alpha = 0.72f),
                    modifier = Modifier.size(20.dp)
                )
            }

            Box {
                IconButton(
                    onClick = { showMenu = true },
                    modifier = Modifier.size(48.dp)
                ) {
                    if (isDownloading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = primaryAccent
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "Options",
                            tint = Color.White.copy(alpha = 0.75f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(strings.playSong) },
                        leadingIcon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                        onClick = {
                            showMenu = false
                            onPlay()
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(if (isDownloaded) strings.downloadedBadge else strings.downloadBtn)
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isDownloaded) Icons.Default.Check else Icons.Default.Download,
                                contentDescription = null,
                                tint = if (isDownloaded) primaryAccent else MaterialTheme.colorScheme.onSurface
                            )
                        },
                        enabled = !isDownloaded && !isDownloading,
                        onClick = {
                            showMenu = false
                            onDownload()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(strings.addToPlaylist) },
                        leadingIcon = { Icon(Icons.Default.PlaylistAdd, contentDescription = null) },
                        onClick = {
                            showMenu = false
                            onAddToPlaylist()
                        }
                    )
                }
            }
        }
    }
}
