package com.example.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.db.FollowedArtistEntity
import com.example.model.FriendUiItem
import com.example.model.PlayerState
import com.example.model.Playlist
import com.example.model.PublicUserProfile
import com.example.model.SharedPlaylist
import com.example.model.SharedPlaylistCollaborator
import com.example.model.SharedPlaylistTrack
import com.example.model.Song
import com.example.ui.components.AddTrackToSharedPlaylistDialog
import com.example.ui.components.InviteFriendsBottomSheet
import com.example.ui.components.SpotifyPlaylistActionBar
import com.example.ui.components.SpotifyPlaylistHeroHeader
import com.example.ui.components.SpotifyPlaylistTrackRow
import com.example.util.ColorExtractor
import com.example.util.LocalAppLanguage
import com.example.util.appStrings
import com.example.util.rememberSocialUpdateCopy
import kotlinx.coroutines.flow.Flow

/**
 * Authentic Spotify-style Playlist Detail view supporting Personal Playlists
 * with dominant cover-color backdrop, 2x2 mosaic collage, Spotify Action Bar,
 * Batch Download All, and 1-tap promotion to Collaborative Shared Playlist.
 */
@Composable
fun PlaylistDetailScreen(
    playlist: Playlist,
    playlistSongsFlow: Flow<List<Song>>,
    playerState: PlayerState,
    ownerDisplayName: String = "",
    onBack: () -> Unit,
    onPlaySong: (Song, List<Song>) -> Unit,
    onTogglePlayPause: () -> Unit = {},
    onRemoveSong: (Long) -> Unit,
    onDeletePlaylist: () -> Unit,
    onToggleFavorite: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit = {},
    onDownloadSong: (Song) -> Unit = {},
    onDownloadAllSongs: (List<Song>) -> Unit = {},
    onShareAndInviteFriends: (Playlist, List<Song>) -> Unit = { _, _ -> },
    followedArtists: List<FollowedArtistEntity> = emptyList(),
    onToggleFollowArtist: (artistName: String, avatarUrl: String, genre: String) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    BackHandler { onBack() }

    val strings = appStrings()
    val language = LocalAppLanguage.current
    val copy = rememberSocialUpdateCopy(language)
    val context = LocalContext.current
    val songs by playlistSongsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val coverUris = remember(songs) {
        songs.mapNotNull { (it.coverUri ?: it.artworkUrl)?.takeIf { uri -> uri.isNotBlank() } }
    }
    val dominantCover = playlist.coverUri ?: coverUris.firstOrNull()

    var heroColor by remember(playlist.id) {
        mutableStateOf(ColorExtractor.deterministicPalette(playlist.name).primaryGlow)
    }
    LaunchedEffect(dominantCover, playlist.name) {
        val pal = ColorExtractor.extractPalette(context, dominantCover, playlist.name)
        heroColor = pal.primaryGlow
    }
    val animatedHeroColor by animateColorAsState(
        targetValue = heroColor,
        animationSpec = tween(550),
        label = "playlist_hero_color"
    )

    val isPlayingThisPlaylist = playerState.isPlaying &&
        playerState.currentSong != null &&
        songs.any { it.id == playerState.currentSong.id }
    val totalDurationMs = remember(songs) { songs.sumOf { maxOf(0L, it.durationMs) } }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to animatedHeroColor.copy(alpha = 0.62f),
                        0.36f to animatedHeroColor.copy(alpha = 0.18f),
                        0.68f to Color(0xFF121212),
                        1.0f to Color(0xFF0A0A0D)
                    )
                )
            )
            .statusBarsPadding()
            .testTag("playlist_detail_screen")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("playlist_detail_back")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = strings.back,
                        tint = Color.White
                    )
                }
                Text(
                    text = playlist.name,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = { showDeleteConfirm = true },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("playlist_detail_delete")
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = strings.deletePlaylist,
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 110.dp)
            ) {
                item {
                    SpotifyPlaylistHeroHeader(
                        title = playlist.name,
                        description = playlist.description,
                        explicitCoverUri = playlist.coverUri,
                        mosaicCoverUris = coverUris,
                        ownerName = ownerDisplayName,
                        collaborators = emptyList(),
                        isCollaborative = false,
                        songCount = songs.size,
                        totalDurationMs = totalDurationMs,
                        seedId = playlist.id
                    )

                    SpotifyPlaylistActionBar(
                        hasTracks = songs.isNotEmpty(),
                        isPlayingPlaylist = isPlayingThisPlaylist,
                        isShuffleEnabled = playerState.isShuffle,
                        isCollaborative = false,
                        onPlayOrPause = {
                            if (isPlayingThisPlaylist) {
                                onTogglePlayPause()
                            } else {
                                songs.firstOrNull()?.let { first -> onPlaySong(first, songs) }
                            }
                        },
                        onToggleShufflePlay = {
                            if (songs.isNotEmpty()) {
                                val shuffled = songs.shuffled()
                                onPlaySong(shuffled.first(), shuffled)
                            }
                        },
                        onDownloadAll = {
                            onDownloadAllSongs(songs)
                            if (songs.isNotEmpty()) {
                                Toast.makeText(
                                    context,
                                    copy.downloadAllStartedToast(songs.size),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onInviteOrShare = { onShareAndInviteFriends(playlist, songs) }
                    )
                }

                if (songs.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp, horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LibraryMusic,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = strings.noSongsInPlaylist,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    itemsIndexed(songs, key = { _, song -> song.id }) { index, song ->
                        SpotifyPlaylistTrackRow(
                            index = index + 1,
                            title = song.title,
                            artist = song.artist,
                            coverUri = song.coverUri ?: song.artworkUrl,
                            songIdSeed = song.id,
                            durationMs = song.durationMs,
                            isCurrent = playerState.currentSong?.id == song.id,
                            isDownloaded = song.isDownloaded,
                            isFavorite = song.isFavorite,
                            onPlay = { onPlaySong(song, songs) },
                            onToggleFavorite = { onToggleFavorite(song) },
                            onDownload = { onDownloadSong(song) },
                            onRemove = { onRemoveSong(song.id) }
                        )
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(strings.deletePlaylist) },
            text = { Text(strings.deletePlaylistConfirm) },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    onDeletePlaylist()
                }) {
                    Text(strings.deletePlaylist, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }
}

/**
 * Collaborative Shared Playlist Detail Screen (Spotify-Style + Real-time Firestore co-editing).
 */
@Composable
fun SharedPlaylistDetailScreen(
    sharedPlaylist: SharedPlaylist,
    myUid: String,
    librarySongs: List<Song>,
    friends: List<FriendUiItem>,
    playerState: PlayerState,
    openInviteImmediately: Boolean = false,
    onConsumeInviteTrigger: () -> Unit = {},
    onBack: () -> Unit,
    onPlaySong: (Song, List<Song>) -> Unit,
    onTogglePlayPause: () -> Unit,
    onDownloadSong: (Song) -> Unit,
    onDownloadAllSongs: (List<Song>) -> Unit,
    onInviteFriend: (PublicUserProfile) -> Unit,
    onAddTrack: (Song) -> Unit,
    onRemoveTrack: (trackId: String) -> Unit,
    onMoveTrack: (fromIndex: Int, toIndex: Int) -> Unit,
    onDeleteOrLeavePlaylist: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler { onBack() }

    val strings = appStrings()
    val language = LocalAppLanguage.current
    val copy = rememberSocialUpdateCopy(language)
    val context = LocalContext.current

    var showInviteSheet by remember { mutableStateOf(openInviteImmediately) }
    var showAddTrackDialog by remember { mutableStateOf(false) }
    var showLeaveOrDeleteDialog by remember { mutableStateOf(false) }

    LaunchedEffect(openInviteImmediately) {
        if (openInviteImmediately) {
            showInviteSheet = true
            onConsumeInviteTrigger()
        }
    }

    val tracksAsSongs = remember(sharedPlaylist.tracks) {
        sharedPlaylist.tracks.mapIndexed { idx, tr ->
            tr.toPlayableSong(idx)
        }
    }
    val coverUris = remember(sharedPlaylist.tracks) {
        sharedPlaylist.tracks.mapNotNull { it.coverUri.takeIf(String::isNotBlank) }
    }
    val dominantCover = sharedPlaylist.coverUri.ifBlank { coverUris.firstOrNull().orEmpty() }

    var heroColor by remember(sharedPlaylist.id) {
        mutableStateOf(ColorExtractor.deterministicPalette(sharedPlaylist.name).primaryGlow)
    }
    LaunchedEffect(dominantCover, sharedPlaylist.name) {
        val pal = ColorExtractor.extractPalette(context, dominantCover.ifBlank { null }, sharedPlaylist.name)
        heroColor = pal.primaryGlow
    }
    val animatedHeroColor by animateColorAsState(
        targetValue = heroColor,
        animationSpec = tween(550),
        label = "shared_playlist_hero_color"
    )

    val collaboratorsList = remember(sharedPlaylist) {
        if (sharedPlaylist.collaborators.isNotEmpty()) {
            sharedPlaylist.collaborators.values.toList()
        } else {
            listOf(
                SharedPlaylistCollaborator(
                    uid = sharedPlaylist.ownerUid,
                    name = sharedPlaylist.ownerName.ifBlank { "Tunify" }
                )
            )
        }
    }
    val isMember = myUid in sharedPlaylist.memberUids
    val isOwner = myUid == sharedPlaylist.ownerUid
    val isPlayingThisPlaylist = playerState.isPlaying &&
        playerState.currentSong != null &&
        tracksAsSongs.any { it.title.equals(playerState.currentSong.title, ignoreCase = true) }
    val totalDurationMs = remember(sharedPlaylist.tracks) {
        sharedPlaylist.tracks.sumOf { maxOf(0L, it.durationMs) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to animatedHeroColor.copy(alpha = 0.64f),
                        0.36f to animatedHeroColor.copy(alpha = 0.18f),
                        0.68f to Color(0xFF121212),
                        1.0f to Color(0xFF0A0A0D)
                    )
                )
            )
            .statusBarsPadding()
            .testTag("shared_playlist_detail_screen")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("shared_playlist_back_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = strings.back,
                        tint = Color.White
                    )
                }
                Text(
                    text = sharedPlaylist.name,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (isMember) {
                    IconButton(
                        onClick = { showLeaveOrDeleteDialog = true },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = if (isOwner) strings.deletePlaylist else copy.leaveSharedPlaylist,
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 110.dp)
            ) {
                item {
                    SpotifyPlaylistHeroHeader(
                        title = sharedPlaylist.name,
                        description = sharedPlaylist.description,
                        explicitCoverUri = sharedPlaylist.coverUri.ifBlank { null },
                        mosaicCoverUris = coverUris,
                        ownerName = sharedPlaylist.ownerName,
                        collaborators = collaboratorsList,
                        isCollaborative = true,
                        songCount = sharedPlaylist.tracks.size,
                        totalDurationMs = totalDurationMs,
                        seedId = sharedPlaylist.id.hashCode().toLong()
                    )

                    SpotifyPlaylistActionBar(
                        hasTracks = tracksAsSongs.isNotEmpty(),
                        isPlayingPlaylist = isPlayingThisPlaylist,
                        isShuffleEnabled = playerState.isShuffle,
                        isCollaborative = true,
                        onPlayOrPause = {
                            if (isPlayingThisPlaylist) {
                                onTogglePlayPause()
                            } else {
                                tracksAsSongs.firstOrNull()?.let { first -> onPlaySong(first, tracksAsSongs) }
                            }
                        },
                        onToggleShufflePlay = {
                            if (tracksAsSongs.isNotEmpty()) {
                                val shuffled = tracksAsSongs.shuffled()
                                onPlaySong(shuffled.first(), shuffled)
                            }
                        },
                        onDownloadAll = {
                            onDownloadAllSongs(tracksAsSongs)
                            if (tracksAsSongs.isNotEmpty()) {
                                Toast.makeText(
                                    context,
                                    copy.downloadAllStartedToast(tracksAsSongs.size),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onInviteOrShare = { showInviteSheet = true },
                        onAddTrack = if (isMember) ({ showAddTrackDialog = true }) else null
                    )
                }

                if (sharedPlaylist.tracks.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp, horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LibraryMusic,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = strings.noSongsInPlaylist,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    itemsIndexed(sharedPlaylist.tracks, key = { idx, tr -> "${tr.trackId}_$idx" }) { index, track ->
                        val playable = tracksAsSongs.getOrNull(index) ?: track.toPlayableSong(index)
                        val isCurrent = playerState.currentSong != null &&
                            playerState.currentSong.title.equals(track.title, ignoreCase = true)
                        SpotifyPlaylistTrackRow(
                            index = index + 1,
                            title = track.title,
                            artist = track.artist,
                            coverUri = track.coverUri.ifBlank { null },
                            songIdSeed = track.trackId.hashCode().toLong(),
                            durationMs = track.durationMs,
                            isCurrent = isCurrent,
                            isDownloaded = false,
                            addedByName = track.addedByName.ifBlank { null },
                            canMoveUp = isMember && index > 0,
                            canMoveDown = isMember && index < sharedPlaylist.tracks.lastIndex,
                            onPlay = { onPlaySong(playable, tracksAsSongs) },
                            onDownload = { onDownloadSong(playable) },
                            onMoveUp = if (isMember && index > 0) {
                                { onMoveTrack(index, index - 1) }
                            } else null,
                            onMoveDown = if (isMember && index < sharedPlaylist.tracks.lastIndex) {
                                { onMoveTrack(index, index + 1) }
                            } else null,
                            onRemove = {
                                if (isMember) onRemoveTrack(track.trackId)
                            }
                        )
                    }
                }
            }
        }
    }

    if (showInviteSheet) {
        InviteFriendsBottomSheet(
            sharedPlaylist = sharedPlaylist,
            friends = friends,
            onInviteFriend = { friend -> onInviteFriend(friend) },
            onDismiss = { showInviteSheet = false }
        )
    }

    if (showAddTrackDialog) {
        AddTrackToSharedPlaylistDialog(
            librarySongs = librarySongs,
            onSelectSong = { song ->
                onAddTrack(song)
                showAddTrackDialog = false
            },
            onDismiss = { showAddTrackDialog = false }
        )
    }

    if (showLeaveOrDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showLeaveOrDeleteDialog = false },
            title = { Text(if (isOwner) strings.deletePlaylist else copy.leaveSharedPlaylist) },
            text = { Text(strings.deletePlaylistConfirm) },
            confirmButton = {
                TextButton(onClick = {
                    showLeaveOrDeleteDialog = false
                    onDeleteOrLeavePlaylist()
                }) {
                    Text(
                        text = if (isOwner) strings.deletePlaylist else copy.leaveSharedPlaylist,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveOrDeleteDialog = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }
}

private fun SharedPlaylistTrack.toPlayableSong(index: Int): Song {
    val stableId = -10_000L - kotlin.math.abs((trackId + title + index).hashCode().toLong())
    return Song(
        id = stableId,
        localUri = sourceUrl,
        title = title,
        artist = artist.ifBlank { "Tunify" },
        album = album.ifBlank { "Tunify" },
        durationMs = durationMs,
        coverUri = coverUri.ifBlank { null },
        artworkUrl = coverUri.ifBlank { null },
        isDownloaded = false,
        sourceUrl = sourceUrl.ifBlank { null }
    )
}
