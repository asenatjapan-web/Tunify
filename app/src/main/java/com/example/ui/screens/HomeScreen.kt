package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.db.FollowedArtistEntity
import com.example.model.AppReleaseInfo
import com.example.model.BroadcastNotification
import com.example.model.PlayerState
import com.example.model.Song
import com.example.model.UserProfile
import com.example.ui.components.InAppBroadcastBanner
import com.example.ui.components.InAppUpdateBanner
import com.example.ui.components.SongArtwork
import com.example.ui.components.SongItemRow
import com.example.util.ArtistNormalizer
import com.example.util.LocalAppLanguage
import com.example.util.appStrings
import com.example.util.rememberSocialUpdateCopy
import com.example.util.rememberUpgradeCopy
import com.example.ui.theme.tabularNums
import java.util.Calendar

@Composable
fun HomeScreen(
    userProfile: UserProfile = UserProfile(),
    allSongs: List<Song>,
    recentlyPlayedSongs: List<Song>,
    recentlyAddedSongs: List<Song>,
    favoriteSongs: List<Song>,
    downloadedSongs: List<Song>,
    playerState: PlayerState,
    onPlaySong: (Song, List<Song>) -> Unit,
    onToggleFavorite: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onDeleteSong: (Song) -> Unit,
    onDownloadSong: (Song) -> Unit = {},
    onShareLyricCard: (Song) -> Unit = {},
    onNavigateToImport: () -> Unit,
    onNavigateToDownloads: () -> Unit,
    onNavigateToFavorites: () -> Unit,
    onNavigateToLibrary: () -> Unit,
    onNavigateToSettings: () -> Unit = {},
    onOpenStats: () -> Unit = {},
    unreadNotificationCount: Int = 0,
    updateBannerRelease: AppReleaseInfo? = null,
    bannerBroadcast: BroadcastNotification? = null,
    onOpenNotifications: () -> Unit = {},
    onOpenFriends: () -> Unit = {},
    updateDownloading: Boolean = false,
    updateDownloadProgress: Float = 0f,
    hasDownloadedApk: Boolean = false,
    updateDownloadError: String? = null,
    onUpdateNow: () -> Unit = {},
    onDismissUpdateBanner: () -> Unit = {},
    onDismissBroadcastBanner: (String) -> Unit = {},
    followedArtists: List<FollowedArtistEntity> = emptyList(),
    onToggleFollowArtist: (artistName: String, avatarUrl: String, genre: String) -> Unit = { _, _, _ -> },
    onOpenArtistProfile: (artistName: String, avatarUrl: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val strings = appStrings()
    val language = LocalAppLanguage.current
    val copy = rememberUpgradeCopy(language)
    val socialCopy = rememberSocialUpdateCopy(language)
    val followedCanonicalIds = remember(followedArtists) {
        followedArtists.map { ArtistNormalizer.canonicalArtistId(it.artistName) }.toSet()
    }

    val greetingText = remember(strings) {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        when {
            hour in 5..11 -> strings.greetingMorning
            hour in 12..17 -> strings.greetingAfternoon
            else -> strings.greetingEvening
        }
    }

    val recentList = if (recentlyPlayedSongs.isNotEmpty()) recentlyPlayedSongs else allSongs.take(10)
    val quickPickSongs = remember(recentlyPlayedSongs, favoriteSongs, allSongs) {
        (recentlyPlayedSongs + favoriteSongs + allSongs)
            .distinctBy { it.id }
            .take(6)
    }
    val addedList = if (recentlyAddedSongs.isNotEmpty()) recentlyAddedSongs else allSongs.take(15)

    val primaryTint = MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)
    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val wash = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to primaryTint,
                        0.20f to Color.Transparent,
                        1.0f to Color.Transparent
                    )
                )
                onDrawBehind {
                    drawRect(brush = wash)
                }
            }
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("home_screen"),
            contentPadding = PaddingValues(bottom = 132.dp)
        ) {
            // Spotify-grade Top Header: Google Avatar + Greeting + Brand Logo + Clean Action Pills
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp, bottom = 10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .border(
                                    1.5.dp,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                                    CircleShape
                                )
                                .clickable(onClick = onNavigateToSettings)
                                .testTag("home_profile_avatar"),
                            contentAlignment = Alignment.Center
                        ) {
                            if (!userProfile.avatarUri.isNullOrBlank()) {
                                AsyncImage(
                                    model = userProfile.avatarUri,
                                    contentDescription = userProfile.displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Person,
                                    contentDescription = userProfile.displayName,
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = greetingText,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 22.sp
                                ),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (userProfile.isSignedIn && userProfile.displayName.isNotBlank()) {
                                Text(
                                    text = userProfile.displayName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Box(
                            modifier = Modifier.size(48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            IconButton(
                                onClick = onOpenNotifications,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("home_notifications_bell")
                            ) {
                                Icon(
                                    imageVector = if (unreadNotificationCount > 0) Icons.Filled.Notifications else Icons.Outlined.Notifications,
                                    contentDescription = socialCopy.bellContentDesc,
                                    tint = if (unreadNotificationCount > 0) MaterialTheme.colorScheme.primary else Color.White,
                                    modifier = Modifier.size(23.dp)
                                )
                            }
                            if (unreadNotificationCount > 0) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 6.dp, end = 5.dp)
                                ) {
                                    Text(
                                        text = if (unreadNotificationCount > 9) "9+" else unreadNotificationCount.toString(),
                                        style = MaterialTheme.typography.labelSmall.tabularNums().copy(
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 9.5.sp
                                        ),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.width(4.dp))

                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f),
                            modifier = Modifier.size(38.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.tunify_original_logo),
                                contentDescription = "Tunify",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(CircleShape)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Clean Spotify-Style Horizontal Quick Filter Pills (Zero legacy AI Mashup clutter!)
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item {
                            SpotifyActionPill(
                                label = strings.homeFilterAll,
                                selected = true,
                                onClick = onNavigateToLibrary,
                                testTag = "home_pill_all"
                            )
                        }
                        item {
                            SpotifyActionPill(
                                label = copy.statsNavChip,
                                icon = Icons.Default.BarChart,
                                iconTint = Color(0xFF34D399),
                                selected = false,
                                onClick = onOpenStats,
                                testTag = "home_pill_stats"
                            )
                        }
                        item {
                            SpotifyActionPill(
                                label = "${strings.homeFilterFavorites} (${favoriteSongs.size})",
                                icon = Icons.Default.Favorite,
                                iconTint = Color(0xFFF43F5E),
                                selected = false,
                                onClick = onNavigateToFavorites,
                                testTag = "home_quick_favorites_btn"
                            )
                        }
                        item {
                            SpotifyActionPill(
                                label = "${strings.homeFilterDownloads} (${downloadedSongs.size})",
                                icon = Icons.Default.DownloadDone,
                                iconTint = MaterialTheme.colorScheme.primary,
                                selected = false,
                                onClick = onNavigateToDownloads,
                                testTag = "home_quick_downloads_btn"
                            )
                        }
                        item {
                            SpotifyActionPill(
                                label = socialCopy.friendsTabLabel,
                                icon = Icons.Default.Group,
                                iconTint = Color(0xFFA78BFA),
                                selected = false,
                                onClick = onOpenFriends,
                                testTag = "home_pill_friends"
                            )
                        }
                        item {
                            SpotifyActionPill(
                                label = strings.quickActionImport,
                                icon = Icons.Default.Add,
                                iconTint = Color.White,
                                selected = false,
                                onClick = onNavigateToImport,
                                testTag = "home_quick_import_btn"
                            )
                        }
                    }
                }
            }

            if (updateBannerRelease != null) {
                item(key = "home_update_banner") {
                    InAppUpdateBanner(
                        release = updateBannerRelease,
                        isDownloading = updateDownloading,
                        downloadProgress = updateDownloadProgress,
                        hasDownloadedApk = hasDownloadedApk,
                        downloadError = updateDownloadError,
                        onUpdateNow = onUpdateNow,
                        onDismiss = onDismissUpdateBanner,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }
            }

            if (bannerBroadcast != null) {
                item(key = "home_broadcast_banner_${bannerBroadcast.id}") {
                    InAppBroadcastBanner(
                        broadcast = bannerBroadcast,
                        onViewInbox = {
                            onDismissBroadcastBanner(bannerBroadcast.id)
                            onOpenNotifications()
                        },
                        onDismiss = { onDismissBroadcastBanner(bannerBroadcast.id) },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }
            }

            // Spotify Signature 2-Column Quick-Pick Grid (up to 6 compact cards)
            if (quickPickSongs.isNotEmpty()) {
                item {
                    val rows = quickPickSongs.chunked(2)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rows.forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                pair.forEach { song ->
                                    val isCurrent = playerState.currentSong?.id == song.id
                                    val displayTitle = remember(song.title) {
                                        song.title.trim().ifBlank { "Tunify" }
                                    }
                                    Surface(
                                        onClick = { onPlaySong(song, quickPickSongs) },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isCurrent) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f)
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(58.dp)
                                            .testTag("home_quick_pick_${song.id}")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxSize()
                                        ) {
                                            SongArtwork(
                                                coverUri = song.coverUri ?: song.artworkUrl,
                                                songId = song.id,
                                                size = 58.dp,
                                                shapeRadius = 10.dp
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text = displayTitle,
                                                style = MaterialTheme.typography.labelLarge.copy(
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 12.5.sp,
                                                    lineHeight = 18.sp
                                                ),
                                                color = if (isCurrent) MaterialTheme.colorScheme.primary else Color.White,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(end = 8.dp)
                                            )
                                            if (isCurrent) {
                                                Icon(
                                                    imageVector = Icons.Default.Equalizer,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier
                                                        .padding(end = 8.dp)
                                                        .size(16.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                if (pair.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            // Jump Back In / Recently Played Horizontal Spotify Carousel
            if (recentList.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 18.dp, end = 10.dp, top = 20.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = strings.homeJumpBackIn,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 20.sp
                            ),
                            color = Color.White
                        )
                        TextButton(onClick = onNavigateToLibrary) {
                            Text(
                                text = strings.viewAll,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }
                    }

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(
                            items = recentList,
                            key = { "recent_${it.id}" },
                            contentType = { "recent_card" }
                        ) { song ->
                            val isCurrent = playerState.currentSong?.id == song.id
                            val displayTitle = remember(song.title) {
                                song.title.trim().ifBlank { "Tunify" }
                            }
                            val displayArtist = remember(song.artist, strings.unknownArtist) {
                                if (ArtistNormalizer.isUnknownArtist(song.artist)) strings.unknownArtist
                                else song.artist.trim()
                            }
                            Column(
                                modifier = Modifier
                                    .width(146.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onPlaySong(song, recentList) }
                            ) {
                                Box(modifier = Modifier.size(146.dp)) {
                                    SongArtwork(
                                        coverUri = song.coverUri ?: song.artworkUrl,
                                        songId = song.id,
                                        size = 146.dp,
                                        shapeRadius = 14.dp
                                    )
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(8.dp)
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isCurrent) MaterialTheme.colorScheme.primary
                                                else Color.Black.copy(alpha = 0.62f)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (isCurrent) Icons.Default.Equalizer else Icons.Default.PlayArrow,
                                            contentDescription = strings.playSong,
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = displayTitle,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.5.sp
                                    ),
                                    color = if (isCurrent) MaterialTheme.colorScheme.primary else Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = displayArtist,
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

            // Recently Added Section
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 10.dp, top = 22.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.recentlyAdded,
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 20.sp
                        ),
                        color = Color.White
                    )
                    TextButton(onClick = onNavigateToLibrary) {
                        Text(
                            text = strings.viewAll,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            if (addedList.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Default.MusicNote,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(38.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = strings.emptySongsDesc,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(
                    items = addedList,
                    key = { "added_${it.id}" },
                    contentType = { "added_song" }
                ) { song ->
                    val artistFollowed = followedCanonicalIds.contains(ArtistNormalizer.canonicalArtistId(song.artist))
                    SongItemRow(
                        song = song,
                        isCurrentSong = playerState.currentSong?.id == song.id,
                        isPlaying = playerState.isPlaying,
                        onPlayClick = { onPlaySong(song, addedList) },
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
                        } else null,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SpotifyActionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    iconTint: Color = Color.White
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .height(36.dp)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.onPrimary else iconTint,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = label,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else Color.White,
                fontSize = 12.5.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}
