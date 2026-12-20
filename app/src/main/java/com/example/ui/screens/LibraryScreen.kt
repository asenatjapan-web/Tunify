package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.db.FollowedArtistEntity
import com.example.model.AudioScanResult
import com.example.model.PlayerState
import com.example.model.Playlist
import com.example.model.SharedPlaylist
import com.example.model.Song
import com.example.ui.components.SongArtwork
import com.example.ui.components.SongItemRow
import com.example.util.AppLanguage
import com.example.util.ArtistImageResolver
import com.example.util.ArtistNormalizer
import com.example.util.LocalAppLanguage
import com.example.util.appStrings
import com.example.util.rememberSocialUpdateCopy
import com.example.util.rememberUpgradeCopy

private data class DeduplicatedArtistGroup(
    val canonicalId: String,
    val displayName: String,
    val songs: List<Song>,
    val coverUri: String?
)

@Composable
fun LibraryScreen(
    allSongs: List<Song>,
    downloadedSongs: List<Song>,
    favoriteSongs: List<Song>,
    playlists: List<Playlist>,
    playerState: PlayerState,
    audioScanResult: AudioScanResult = AudioScanResult(),
    initialFilterTab: Int = 0,
    onPlaySong: (Song, List<Song>) -> Unit,
    onToggleFavorite: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onDeleteSong: (Song) -> Unit,
    onDownloadSong: (Song) -> Unit = {},
    onShareLyricCard: (Song) -> Unit = {},
    onCreatePlaylist: (String) -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onOpenSpotifyImport: () -> Unit = {},
    onScanStorage: () -> Unit,
    followedArtists: List<FollowedArtistEntity> = emptyList(),
    onToggleFollowArtist: (artistName: String, avatarUrl: String, genre: String) -> Unit = { _, _, _ -> },
    sharedPlaylists: List<SharedPlaylist> = emptyList(),
    onOpenSharedPlaylist: (SharedPlaylist) -> Unit = {},
    onJoinSharedPlaylistByCode: (String, (Result<SharedPlaylist>) -> Unit) -> Unit = { _, _ -> },
    onOpenArtistProfile: (artistName: String, avatarUrl: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val strings = appStrings()
    val context = LocalContext.current
    val language = LocalAppLanguage.current
    val copy = rememberUpgradeCopy(language)
    val socialCopy = rememberSocialUpdateCopy(language)
    val followedCanonicalIds = remember(followedArtists) {
        followedArtists.map { ArtistNormalizer.canonicalArtistId(it.artistName) }.toSet()
    }
    var selectedTab by remember(initialFilterTab) { mutableIntStateOf(initialFilterTab) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var showJoinPlaylistDialog by remember { mutableStateOf(false) }
    var joinCodeDraft by remember { mutableStateOf("") }
    var isJoiningPlaylist by remember { mutableStateOf(false) }

    // Deduplicated bilingual artist groups keyed strictly by canonicalArtistId
    val artistGroups = remember(allSongs, language) {
        allSongs
            .groupBy { song ->
                ArtistNormalizer.normalizeTrack(song.title, song.artist, language).canonicalArtistId
            }
            .map { (canonicalId, songs) ->
                val firstNorm = ArtistNormalizer.normalizeTrack(songs.first().title, songs.first().artist, language)
                DeduplicatedArtistGroup(
                    canonicalId = canonicalId,
                    displayName = firstNorm.displayArtist,
                    songs = songs,
                    coverUri = songs.firstOrNull { !it.coverUri.isNullOrBlank() }?.coverUri
                        ?: songs.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
                )
            }
            .sortedByDescending { it.songs.size }
    }

    val displayedSongs = when (selectedTab) {
        1 -> downloadedSongs
        2 -> favoriteSongs
        else -> allSongs
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("library_screen")
    ) {
        // Header Row: Library Title + Scan Now + Shuffle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = strings.libraryTitle,
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 24.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = strings.librarySubtitle(allSongs.size + playlists.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    onClick = onScanStorage,
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .height(38.dp)
                        .testTag("library_scan_now_btn")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (audioScanResult.isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.SdCard,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (audioScanResult.isScanning) strings.scanningBtn else strings.scanNow,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(modifier = Modifier.width(6.dp))

                IconButton(
                    onClick = {
                        val pool = displayedSongs.ifEmpty { allSongs }
                        if (pool.isNotEmpty()) {
                            val shuffled = pool.shuffled()
                            onPlaySong(shuffled.first(), shuffled)
                        }
                    },
                    modifier = Modifier.testTag("library_shuffle_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Shuffle,
                        contentDescription = strings.shufflePlay,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // Two Stat Summary Cards: Favorites & Downloaded
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                onClick = { selectedTab = 2 },
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier
                    .weight(1f)
                    .testTag("library_stat_favorites")
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(Color(0xFFEC4899), Color(0xFFF43F5E))
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Favorite,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = strings.tabFavorites,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                        Text(
                            text = strings.songsCount(favoriteSongs.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Surface(
                onClick = { selectedTab = 1 },
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier
                    .weight(1f)
                    .testTag("library_stat_downloads")
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(Color(0xFF3B82F6), Color(0xFF6366F1))
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.DownloadDone,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = strings.downloadedBadge,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                        Text(
                            text = strings.songsCount(downloadedSongs.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Filter Chips Row (All Songs | Downloads | Favorites | Playlists | Artists)
        val artistsTabLabel = if (language == AppLanguage.ARABIC) "الفنانون" else "Artists"
        val filterLabels = listOf(
            "${strings.tabAllSongs} (${allSongs.size})",
            "${strings.navDownloads} (${downloadedSongs.size})",
            "${strings.tabFavorites} (${favoriteSongs.size})",
            "${strings.tabPlaylists} (${playlists.size + sharedPlaylists.size})",
            "$artistsTabLabel (${artistGroups.size})"
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(
                items = filterLabels.indices.toList(),
                key = { idx -> "filter_$idx" },
                contentType = { "filter_chip" }
            ) { idx ->
                val isSelected = selectedTab == idx
                Surface(
                    onClick = { selectedTab = idx },
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                    modifier = Modifier
                        .border(
                            width = 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(12.dp)
                        )
                        .testTag("library_filter_chip_$idx")
                ) {
                    Text(
                        text = filterLabels[idx],
                        color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }

        // Content List
        when (selectedTab) {
            3 -> {
                // Playlists Tab
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    newPlaylistName = ""
                                    showCreatePlaylistDialog = true
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("library_create_playlist_btn")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = strings.createPlaylistBtn,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    joinCodeDraft = ""
                                    showJoinPlaylistDialog = true
                                },
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("library_join_playlist_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.GroupAdd,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = socialCopy.joinPlaylistBtn,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    item {
                        Surface(
                            onClick = onOpenSpotifyImport,
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, Color(0xFF1DB954).copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("library_import_spotify_btn")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color(0xFF1DB954).copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.QueueMusic,
                                        contentDescription = null,
                                        tint = Color(0xFF1DB954),
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = copy.spotifyImportEntryTitle,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = copy.spotifyImportEntryDesc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = copy.spotifyImportEntryTitle,
                                    tint = Color(0xFF1DB954)
                                )
                            }
                        }
                    }

                    if (sharedPlaylists.isNotEmpty()) {
                        item {
                            Text(
                                text = socialCopy.sharedPlaylistsSectionTitle,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                            )
                        }
                        items(
                            items = sharedPlaylists,
                            key = { "shared_pl_${it.id}" },
                            contentType = { "shared_playlist" }
                        ) { sp ->
                            Surface(
                                onClick = { onOpenSharedPlaylist(sp) },
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("library_shared_playlist_${sp.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        val firstArt = sp.coverUri.ifBlank {
                                            sp.tracks.firstOrNull { it.coverUri.isNotBlank() }?.coverUri.orEmpty()
                                        }
                                        if (firstArt.isNotBlank()) {
                                            SongArtwork(
                                                coverUri = firstArt,
                                                songId = sp.id.hashCode().toLong(),
                                                size = 48.dp,
                                                shapeRadius = 12.dp
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Default.Group,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(26.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = sp.name,
                                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                                color = Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                            ) {
                                                Text(
                                                    text = socialCopy.sharedPlaylistBadge,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = "${socialCopy.collaborativeMeta(sp.memberUids.size)} • ${strings.songsCount(sp.tracks.size)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }

                    if (playlists.isEmpty() && sharedPlaylists.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = strings.noPlaylistsFound,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else if (playlists.isNotEmpty()) {
                        items(
                            items = playlists,
                            key = { "pl_${it.id}" },
                            contentType = { "playlist" }
                        ) { playlist ->
                            Surface(
                                onClick = { onOpenPlaylist(playlist) },
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.primaryContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlaylistPlay,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(14.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = playlist.name,
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (playlist.description.isNotBlank()) {
                                            Text(
                                                text = playlist.description,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            4 -> {
                // Deduplicated Bilingual Artists Tab
                if (artistGroups.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = strings.noSongsFound,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(
                            items = artistGroups,
                            key = { "artist_${it.canonicalId}" },
                            contentType = { "artist_group" }
                        ) { group ->
                            val isFollowed = followedCanonicalIds.contains(group.canonicalId)
                            val savedAvatar = remember(followedArtists, group.canonicalId) {
                                followedArtists.firstOrNull {
                                    ArtistNormalizer.canonicalArtistId(it.artistName) == group.canonicalId
                                }?.avatarUrl.orEmpty()
                            }
                            var artistAvatar by remember(group.canonicalId, savedAvatar, group.coverUri) {
                                mutableStateOf(
                                    ArtistImageResolver.normalizeAvatarUrl(savedAvatar).ifBlank {
                                        ArtistImageResolver.getInitialArtistPhoto(group.displayName, group.coverUri)
                                    }
                                )
                            }
                            var avatarLoadFailed by remember(artistAvatar) { mutableStateOf(false) }
                            LaunchedEffect(group.canonicalId, group.displayName) {
                                if (!ArtistNormalizer.isUnknownArtist(group.displayName) &&
                                    (artistAvatar.isBlank() || avatarLoadFailed || !ArtistImageResolver.isYouTubeAvatarUrl(artistAvatar))
                                ) {
                                    val resolved = ArtistImageResolver.resolveRealArtistPhoto(
                                        context,
                                        group.displayName,
                                        group.coverUri
                                    )
                                    if (resolved.isNotBlank()) {
                                        avatarLoadFailed = false
                                        artistAvatar = resolved
                                    }
                                }
                            }
                            Surface(
                                onClick = {
                                    if (!ArtistNormalizer.isUnknownArtist(group.displayName)) {
                                        onOpenArtistProfile(group.displayName, artistAvatar)
                                    } else {
                                        onPlaySong(group.songs.first(), group.songs)
                                    }
                                },
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("library_artist_card_${group.canonicalId}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(50.dp)
                                            .clip(CircleShape)
                                            .background(
                                                Brush.linearGradient(
                                                    listOf(
                                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.78f),
                                                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.78f)
                                                    )
                                                )
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (artistAvatar.isNotBlank() && !avatarLoadFailed) {
                                            AsyncImage(
                                                model = artistAvatar,
                                                contentDescription = group.displayName,
                                                contentScale = ContentScale.Crop,
                                                onError = { avatarLoadFailed = true },
                                                onSuccess = { avatarLoadFailed = false },
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clip(CircleShape)
                                            )
                                        } else {
                                            Text(
                                                text = group.displayName.trim().take(1).uppercase(),
                                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                                color = MaterialTheme.colorScheme.onPrimary
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = group.displayName,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = strings.songsCount(group.songs.size),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (!ArtistNormalizer.isUnknownArtist(group.displayName)) {
                                        Surface(
                                            onClick = { onToggleFollowArtist(group.displayName, artistAvatar, "") },
                                            shape = RoundedCornerShape(14.dp),
                                            color = if (isFollowed) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.08f),
                                            border = BorderStroke(
                                                1.dp,
                                                if (isFollowed) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.14f)
                                            ),
                                            modifier = Modifier.testTag("library_artist_follow_${group.canonicalId}")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = if (isFollowed) Icons.Default.Check else Icons.Default.PersonAdd,
                                                    contentDescription = null,
                                                    tint = if (isFollowed) MaterialTheme.colorScheme.primary else Color.White,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = if (isFollowed) strings.followingBtn else strings.followBtn,
                                                    color = if (isFollowed) MaterialTheme.colorScheme.primary else Color.White,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(4.dp))
                                    }
                                    IconButton(
                                        onClick = { onPlaySong(group.songs.first(), group.songs) }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = strings.playSong,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                if (displayedSongs.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (selectedTab == 2) strings.noFavoritesFound else strings.noSongsFound,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 120.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(
                            items = displayedSongs,
                            key = { "lib_${it.id}" },
                            contentType = { "library_song" }
                        ) { song ->
                            val artistFollowed = followedCanonicalIds.contains(ArtistNormalizer.canonicalArtistId(song.artist))
                            SongItemRow(
                                song = song,
                                isCurrentSong = playerState.currentSong?.id == song.id,
                                isPlaying = playerState.isPlaying,
                                onPlayClick = { onPlaySong(song, displayedSongs) },
                                onFavoriteToggle = { onToggleFavorite(song) },
                                onAddToPlaylist = { onAddToPlaylist(song) },
                                onDelete = { onDeleteSong(song) },
                                onDownload = { onDownloadSong(song) },
                                onShareLyricCard = { onShareLyricCard(song) },
                                isArtistFollowed = artistFollowed,
                                onToggleFollowArtist = {
                                    onToggleFollowArtist(
                                        song.artist,
                                        song.coverUri ?: song.artworkUrl ?: "",
                                        ""
                                    )
                                },
                                onArtistClick = if (!ArtistNormalizer.isUnknownArtist(song.artist)) {
                                    { onOpenArtistProfile(song.artist, song.coverUri ?: song.artworkUrl ?: "") }
                                } else null
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreatePlaylistDialog) {
        AlertDialog(
            onDismissRequest = { showCreatePlaylistDialog = false },
            title = { Text(strings.createPlaylistTitle, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    label = { Text(strings.playlistNameLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newPlaylistName.isNotBlank()) {
                            onCreatePlaylist(newPlaylistName.trim())
                            showCreatePlaylistDialog = false
                        }
                    },
                    enabled = newPlaylistName.isNotBlank()
                ) {
                    Text(strings.createPlaylistBtn)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreatePlaylistDialog = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    if (showJoinPlaylistDialog) {
        AlertDialog(
            onDismissRequest = { if (!isJoiningPlaylist) showJoinPlaylistDialog = false },
            title = { Text(socialCopy.joinPlaylistDialogTitle, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = joinCodeDraft,
                    onValueChange = { joinCodeDraft = it },
                    label = { Text(socialCopy.joinPlaylistCodeLabel) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("join_playlist_code_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = joinCodeDraft.trim()
                        if (trimmed.isNotBlank() && !isJoiningPlaylist) {
                            isJoiningPlaylist = true
                            onJoinSharedPlaylistByCode(trimmed) { res ->
                                isJoiningPlaylist = false
                                res.onSuccess { joinedPlaylist ->
                                    Toast.makeText(
                                        context,
                                        socialCopy.joinPlaylistSuccess(joinedPlaylist.name),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    showJoinPlaylistDialog = false
                                }.onFailure { err ->
                                    val msg = err.localizedMessage?.takeIf { it.isNotBlank() } ?: socialCopy.joinPlaylistNotFound
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    },
                    enabled = joinCodeDraft.isNotBlank() && !isJoiningPlaylist,
                    modifier = Modifier.testTag("confirm_join_playlist_btn")
                ) {
                    if (isJoiningPlaylist) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text(socialCopy.joinPlaylistBtn)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showJoinPlaylistDialog = false },
                    enabled = !isJoiningPlaylist
                ) {
                    Text(strings.cancel)
                }
            }
        )
    }
}
