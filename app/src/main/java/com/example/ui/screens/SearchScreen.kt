package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.db.FollowedArtistEntity
import com.example.download.AudioDownloadManager
import com.example.model.DownloadStatus
import com.example.model.DownloadTask
import com.example.model.MusicResultType
import com.example.model.PlayerState
import com.example.model.Song
import com.example.model.YouTubeSearchResult
import com.example.service.VibeSourceMode
import com.example.ui.components.SongItemRow
import com.example.util.AppLanguage
import com.example.util.ArtistImageResolver
import com.example.util.ArtistNormalizer
import com.example.util.LocalAppLanguage
import com.example.util.appStrings
import com.example.util.rememberUpgradeCopy
import com.example.viewmodel.MusicViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun SearchScreen(
    allSongs: List<Song>,
    ytSearchResults: List<YouTubeSearchResult>,
    suggestedSongs: List<YouTubeSearchResult> = emptyList(),
    isLoadingSuggestions: Boolean = false,
    recentSearches: List<String> = emptyList(),
    isSearchingYt: Boolean,
    ytSearchError: String?,
    playerState: PlayerState,
    downloadTasks: Map<String, DownloadTask>,
    aiVibeState: MusicViewModel.AiVibeUiState = MusicViewModel.AiVibeUiState.Idle,
    vibeSourceMode: VibeSourceMode = VibeSourceMode.YOUTUBE_DISCOVERY,
    onSetVibeSourceMode: (VibeSourceMode) -> Unit = {},
    onRunAiVibeSearch: (String, VibeSourceMode) -> Unit = { _, _ -> },
    onClearAiVibeSearch: () -> Unit = {},
    onPlayAllVibeYouTube: (List<YouTubeSearchResult>) -> Unit = {},
    onLoadSuggestions: (Boolean) -> Unit = {},
    onClearRecentSearches: () -> Unit = {},
    onSearchYouTube: (String, MusicResultType, Long) -> Unit,
    onClearYouTubeSearch: () -> Unit,
    onPlayLocalSong: (Song, List<Song>) -> Unit,
    onPlayOnlineResult: (YouTubeSearchResult) -> Unit,
    onDownloadResult: (YouTubeSearchResult) -> Unit,
    onAddOnlineToFavorites: (YouTubeSearchResult) -> Unit,
    onToggleFavorite: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onDeleteSong: (Song) -> Unit,
    onDownloadSong: (Song) -> Unit = {},
    onShareLyricCard: (Song) -> Unit = {},
    onOpenSpotifyImport: () -> Unit = {},
    followedArtists: List<FollowedArtistEntity> = emptyList(),
    onToggleFollowArtist: (artistName: String, avatarUrl: String, genre: String) -> Unit = { _, _, _ -> },
    onOpenArtistProfile: (artistName: String, avatarUrl: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val strings = appStrings()
    val language = LocalAppLanguage.current
    val copy = rememberUpgradeCopy(language)
    val focusManager = LocalFocusManager.current
    val followedCanonicalIds = remember(followedArtists) {
        followedArtists.map { ArtistNormalizer.canonicalArtistId(it.artistName) }.toSet()
    }
    var query by remember { mutableStateOf("") }
    var vibeQuery by remember { mutableStateOf("") }
    // 0 = Online, 1 = AI Vibe Search, 2 = My Library
    var selectedMode by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        onLoadSuggestions(false)
    }

    var filteredLocalSongs by remember { mutableStateOf(allSongs) }
    LaunchedEffect(query, allSongs, selectedMode) {
        val clean = query.trim().lowercase()
        if (clean.isBlank()) {
            filteredLocalSongs = allSongs
        } else {
            if (selectedMode == 2) delay(90L)
            filteredLocalSongs = withContext(Dispatchers.Default) {
                allSongs.filter {
                    it.title.lowercase().contains(clean) ||
                        it.artist.lowercase().contains(clean) ||
                        it.album.lowercase().contains(clean)
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("search_screen")
    ) {
        // Header
        Text(
            text = strings.navSearch,
            style = MaterialTheme.typography.headlineMedium.copy(
                fontWeight = FontWeight.ExtraBold,
                fontSize = 26.sp
            ),
            color = Color.White,
            modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 6.dp)
        )

        // 3-Mode Selector: Online | AI Vibe Search | My Library
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                val selected = selectedMode == 0
                Surface(
                    onClick = {
                        selectedMode = 0
                        if (query.isNotBlank() && ytSearchResults.isEmpty()) {
                            onSearchYouTube(query, MusicResultType.SONGS, 0L)
                        }
                    },
                    shape = RoundedCornerShape(20.dp),
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .height(38.dp)
                        .testTag("search_tab_online")
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = strings.searchOnlinePill,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            item {
                val selected = selectedMode == 1
                Surface(
                    onClick = { selectedMode = 1 },
                    shape = RoundedCornerShape(20.dp),
                    color = Color.Transparent,
                    border = if (!selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)) else null,
                    modifier = Modifier
                        .height(38.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            if (selected) {
                                Brush.horizontalGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primary,
                                        MaterialTheme.colorScheme.secondary
                                    )
                                )
                            } else {
                                Brush.horizontalGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.surfaceContainer,
                                        MaterialTheme.colorScheme.surfaceContainer
                                    )
                                )
                            }
                        )
                        .testTag("search_tab_ai_vibe")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = copy.aiVibeTabTitle,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            item {
                val selected = selectedMode == 2
                Surface(
                    onClick = { selectedMode = 2 },
                    shape = RoundedCornerShape(20.dp),
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .height(38.dp)
                        .testTag("search_tab_local")
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = strings.searchMyLibraryPill,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Standard Search Bar (for Online and My Library modes)
        if (selectedMode != 1) {
            OutlinedTextField(
                value = query,
                onValueChange = { newValue ->
                    query = newValue
                    if (selectedMode == 0) {
                        if (newValue.isBlank()) {
                            onClearYouTubeSearch()
                        } else if (newValue.trim().length >= 2) {
                            onSearchYouTube(newValue, MusicResultType.SONGS, 300L)
                        }
                    }
                },
                placeholder = {
                    Text(
                        text = if (selectedMode == 0) strings.searchInitialTitle else strings.searchLocalPlaceholder,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = strings.navSearch,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                query = ""
                                onClearYouTubeSearch()
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = strings.clearHistory,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = Color.Transparent
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        focusManager.clearFocus()
                        if (selectedMode == 0 && query.isNotBlank()) {
                            onSearchYouTube(query, MusicResultType.SONGS, 0L)
                        }
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .testTag("search_input_field")
            )
        }

        // Prominent Spotify Playlist Importer entry point at top of Search (auto-hides during active search results)
        AnimatedVisibility(
            visible = selectedMode == 1 || (query.isBlank() && !isSearchingYt),
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Surface(
                onClick = onOpenSpotifyImport,
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.78f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("search_import_spotify_btn")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.08f),
                                    Color.Transparent
                                )
                            )
                        )
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primary,
                                        MaterialTheme.colorScheme.secondary
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.QueueMusic,
                            contentDescription = copy.spotifyImportEntryTitle,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(21.dp)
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
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = copy.spotifySearchCtaPill,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
        }

        // Main Results Area
        when (selectedMode) {
            // ==================== ONLINE YOUTUBE SEARCH ====================
            0 -> {
                when {
                    isSearchingYt -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.height(14.dp))
                                Text(
                                    text = strings.searchingOnline,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    ytSearchError != null && ytSearchResults.isEmpty() && query.isNotBlank() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = ytSearchError,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                TextButton(
                                    onClick = {
                                        if (query.isNotBlank()) onSearchYouTube(query, MusicResultType.SONGS, 0L)
                                    }
                                ) {
                                    Text(strings.retryBtn, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    query.isNotBlank() && ytSearchResults.isNotEmpty() -> {
                        val matchedSearchArtists = remember(ytSearchResults) {
                            ytSearchResults
                                .mapNotNull { res ->
                                    val rawArtist = res.artist.trim()
                                    if (rawArtist.isBlank() || ArtistNormalizer.isUnknownArtist(rawArtist)) {
                                        null
                                    } else {
                                        val norm = ArtistNormalizer.normalizeArtist(rawArtist)
                                        Triple(norm.canonicalId, norm.displayName.ifBlank { rawArtist }, res)
                                    }
                                }
                                .distinctBy { it.first }
                                .take(3)
                        }
                        LazyColumn(
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 130.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            if (matchedSearchArtists.isNotEmpty()) {
                                item(key = "search_artists_strip") {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        Text(
                                            text = copy.searchArtistsSectionTitle,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                                        )
                                        LazyRow(
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp)
                                        ) {
                                            items(
                                                items = matchedSearchArtists,
                                                key = { "search_artist_${it.first}" },
                                                contentType = { "search_artist" }
                                            ) { (canonId, artistName, sampleTrack) ->
                                                val isFollowed = followedCanonicalIds.contains(canonId)
                                                SearchArtistMiniCard(
                                                    artistName = artistName,
                                                    canonicalId = canonId,
                                                    fallbackCoverUrl = sampleTrack.thumbnailUrl,
                                                    isFollowed = isFollowed,
                                                    onOpenProfile = { resolvedAvatar ->
                                                        onOpenArtistProfile(
                                                            artistName,
                                                            resolvedAvatar.ifBlank { sampleTrack.thumbnailUrl }
                                                        )
                                                    },
                                                    onToggleFollow = { resolvedAvatar ->
                                                        onToggleFollowArtist(artistName, resolvedAvatar, "")
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            items(
                                items = ytSearchResults,
                                key = { "res_${it.id.ifBlank { it.url }}" },
                                contentType = { "online_track" }
                            ) { item ->
                                val isFollowed = followedCanonicalIds.contains(ArtistNormalizer.canonicalArtistId(item.artist))
                                OnlineTrackRow(
                                    item = item,
                                    allSongs = allSongs,
                                    playerState = playerState,
                                    downloadTasks = downloadTasks,
                                    onPlayLocalSong = onPlayLocalSong,
                                    onPlayOnlineResult = onPlayOnlineResult,
                                    onDownloadResult = onDownloadResult,
                                    onAddOnlineToFavorites = onAddOnlineToFavorites,
                                    onAddToPlaylist = onAddToPlaylist,
                                    onShareLyricCard = onShareLyricCard,
                                    isArtistFollowed = isFollowed,
                                    onToggleFollowArtist = {
                                        onToggleFollowArtist(item.artist, item.thumbnailUrl, "")
                                    },
                                    onArtistClick = if (!ArtistNormalizer.isUnknownArtist(item.artist)) {
                                        { onOpenArtistProfile(item.artist, item.thumbnailUrl) }
                                    } else null
                                )
                            }
                        }
                    }

                    else -> {
                        LazyColumn(
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 130.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            if (recentSearches.isNotEmpty()) {
                                item {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 6.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = strings.searchHistory,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = Color.White
                                        )
                                        TextButton(onClick = onClearRecentSearches) {
                                            Text(
                                                text = strings.clearHistory,
                                                fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }

                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        items(
                                            items = recentSearches,
                                            key = { "recent_$it" },
                                            contentType = { "recent_chip" }
                                        ) { recentTerm ->
                                            Surface(
                                                onClick = {
                                                    query = recentTerm
                                                    focusManager.clearFocus()
                                                    onSearchYouTube(recentTerm, MusicResultType.SONGS, 0L)
                                                },
                                                shape = RoundedCornerShape(18.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.History,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text = recentTerm,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontSize = 12.5.sp,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                }
                            }

                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(
                                            text = strings.searchSuggestedTitle,
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 18.sp
                                            ),
                                            color = Color.White
                                        )
                                        Text(
                                            text = strings.searchSuggestedSubtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = { onLoadSuggestions(true) },
                                        modifier = Modifier.testTag("search_refresh_suggestions")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = strings.searchRefreshSuggestions,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }

                            if (isLoadingSuggestions && suggestedSongs.isEmpty()) {
                                item {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 48.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(32.dp),
                                            strokeWidth = 2.5.dp
                                        )
                                    }
                                }
                            } else if (suggestedSongs.isEmpty()) {
                                item {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 24.dp, vertical = 40.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                                modifier = Modifier.size(64.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = Icons.Default.MusicNote,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(30.dp)
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(14.dp))
                                            Text(
                                                text = strings.searchInstantStreamTitle,
                                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                                color = Color.White,
                                                textAlign = TextAlign.Center
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                text = strings.searchInstantStreamDesc,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                textAlign = TextAlign.Center,
                                                lineHeight = 19.sp
                                            )
                                        }
                                    }
                                }
                            } else {
                                items(
                                    items = suggestedSongs,
                                    key = { "sug_${it.id.ifBlank { it.url }}" },
                                    contentType = { "online_track" }
                                ) { item ->
                                    val isFollowed = followedCanonicalIds.contains(ArtistNormalizer.canonicalArtistId(item.artist))
                                    OnlineTrackRow(
                                        item = item,
                                        allSongs = allSongs,
                                        playerState = playerState,
                                        downloadTasks = downloadTasks,
                                        onPlayLocalSong = onPlayLocalSong,
                                        onPlayOnlineResult = onPlayOnlineResult,
                                        onDownloadResult = onDownloadResult,
                                        onAddOnlineToFavorites = onAddOnlineToFavorites,
                                        onAddToPlaylist = onAddToPlaylist,
                                        onShareLyricCard = onShareLyricCard,
                                        isArtistFollowed = isFollowed,
                                        onToggleFollowArtist = {
                                            onToggleFollowArtist(item.artist, item.thumbnailUrl, "")
                                        },
                                        onArtistClick = if (!ArtistNormalizer.isUnknownArtist(item.artist)) {
                                            { onOpenArtistProfile(item.artist, item.thumbnailUrl) }
                                        } else null
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ==================== AI VIBE SEARCH (REAL YOUTUBE DISCOVERY + LIBRARY) ====================
            1 -> {
                LazyColumn(
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 136.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("ai_vibe_search_panel")
                ) {
                    // Header & Prompt Input Card
                    item {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = Color(0xFF181818),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(
                                                Brush.linearGradient(
                                                    listOf(
                                                        MaterialTheme.colorScheme.primary,
                                                        MaterialTheme.colorScheme.secondary
                                                    )
                                                )
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = copy.aiVibeHeader,
                                            color = Color.White,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 16.sp
                                        )
                                        Text(
                                            text = copy.aiVibeSubtitle,
                                            color = Color.White.copy(alpha = 0.65f),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            lineHeight = 18.sp
                                        )
                                    }
                                }

                                // Source Toggle: YouTube Discovery (DEFAULT) vs My Library
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val isYt = vibeSourceMode == VibeSourceMode.YOUTUBE_DISCOVERY
                                    Surface(
                                        onClick = { onSetVibeSourceMode(VibeSourceMode.YOUTUBE_DISCOVERY) },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isYt) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.05f),
                                        border = BorderStroke(
                                            1.dp,
                                            if (isYt) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.12f)
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(38.dp)
                                            .testTag("ai_vibe_source_youtube")
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxSize(),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Public,
                                                contentDescription = null,
                                                tint = if (isYt) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.6f),
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = copy.aiVibeSourceYouTube,
                                                color = if (isYt) Color.White else Color.White.copy(alpha = 0.68f),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    Surface(
                                        onClick = { onSetVibeSourceMode(VibeSourceMode.MY_LIBRARY) },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (!isYt) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.05f),
                                        border = BorderStroke(
                                            1.dp,
                                            if (!isYt) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.12f)
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(38.dp)
                                            .testTag("ai_vibe_source_library")
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxSize(),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.LibraryMusic,
                                                contentDescription = null,
                                                tint = if (!isYt) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.6f),
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = copy.aiVibeSourceLibrary,
                                                color = if (!isYt) Color.White else Color.White.copy(alpha = 0.68f),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }

                                // Free-form mood input
                                OutlinedTextField(
                                    value = vibeQuery,
                                    onValueChange = { vibeQuery = it },
                                    placeholder = {
                                        Text(
                                            text = copy.aiVibePlaceholder,
                                            color = Color.White.copy(alpha = 0.45f),
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    trailingIcon = {
                                        if (vibeQuery.isNotBlank()) {
                                            IconButton(
                                                onClick = {
                                                    vibeQuery = ""
                                                    onClearAiVibeSearch()
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = strings.clearHistory,
                                                    tint = Color.White.copy(alpha = 0.65f)
                                                )
                                            }
                                        }
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = Color.White.copy(alpha = 0.06f),
                                        unfocusedContainerColor = Color.White.copy(alpha = 0.04f),
                                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                                        unfocusedBorderColor = Color.White.copy(alpha = 0.14f),
                                        focusedTextColor = Color.White,
                                        unfocusedTextColor = Color.White
                                    ),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(
                                        onSearch = {
                                            focusManager.clearFocus()
                                            if (vibeQuery.isNotBlank()) {
                                                onRunAiVibeSearch(vibeQuery, vibeSourceMode)
                                            }
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("ai_vibe_input_field")
                                )

                                // 5 Bilingual Quick Mood Chips
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(copy.aiVibeChips) { chip ->
                                        Surface(
                                            onClick = {
                                                vibeQuery = chip
                                                focusManager.clearFocus()
                                                onRunAiVibeSearch(chip, vibeSourceMode)
                                            },
                                            shape = RoundedCornerShape(18.dp),
                                            color = Color.White.copy(alpha = 0.08f),
                                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                                            modifier = Modifier.testTag("ai_vibe_chip_$chip")
                                        ) {
                                            Text(
                                                text = chip,
                                                color = Color.White,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                            )
                                        }
                                    }
                                }

                                // Primary Generate CTA
                                Button(
                                    onClick = {
                                        focusManager.clearFocus()
                                        if (vibeQuery.isNotBlank()) {
                                            onRunAiVibeSearch(vibeQuery, vibeSourceMode)
                                        }
                                    },
                                    enabled = vibeQuery.isNotBlank() && aiVibeState !is MusicViewModel.AiVibeUiState.Loading,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("ai_vibe_generate_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = copy.aiVibeGenerateBtn,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 14.sp
                                    )
                                }
                            }
                        }
                    }

                    // Vibe Search State Results
                    when (val state = aiVibeState) {
                        MusicViewModel.AiVibeUiState.Idle -> {
                            // Waiting for user vibe selection or input
                        }

                        MusicViewModel.AiVibeUiState.Loading -> {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 32.dp, horizontal = 20.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        CircularProgressIndicator(
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(34.dp),
                                            strokeWidth = 3.dp
                                        )
                                        Spacer(modifier = Modifier.height(14.dp))
                                        Text(
                                            text = copy.aiVibeGenerating,
                                            color = Color.White.copy(alpha = 0.82f),
                                            fontSize = 13.5.sp,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }

                        is MusicViewModel.AiVibeUiState.Error -> {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(18.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = state.message,
                                            color = Color.White,
                                            fontSize = 13.5.sp,
                                            textAlign = TextAlign.Center
                                        )
                                        Spacer(modifier = Modifier.height(10.dp))
                                        TextButton(
                                            onClick = {
                                                if (vibeQuery.isNotBlank()) {
                                                    onRunAiVibeSearch(vibeQuery, vibeSourceMode)
                                                }
                                            }
                                        ) {
                                            Text(strings.retryBtn, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }

                        is MusicViewModel.AiVibeUiState.Success -> {
                            val res = state.result
                            val playlistTitle = if (language == AppLanguage.ARABIC) {
                                res.playlistTitleAr.ifBlank { res.playlistTitleEn }
                            } else {
                                res.playlistTitleEn.ifBlank { res.playlistTitleAr }
                            }
                            val playlistDesc = if (language == AppLanguage.ARABIC) {
                                res.vibeDescriptionAr.ifBlank { res.vibeDescriptionEn }
                            } else {
                                res.vibeDescriptionEn.ifBlank { res.vibeDescriptionAr }
                            }
                            // Curated Vibe Playlist Header Card
                            item {
                                val defaultAccent = MaterialTheme.colorScheme.primary
                                val vibeAccent = runCatching {
                                    Color(android.graphics.Color.parseColor(res.accentColorHex))
                                }.getOrDefault(defaultAccent)
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = Color.Transparent,
                                    border = BorderStroke(1.dp, vibeAccent.copy(alpha = 0.4f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(
                                            Brush.horizontalGradient(
                                                listOf(
                                                    vibeAccent.copy(alpha = 0.22f),
                                                    MaterialTheme.colorScheme.surfaceContainer
                                                )
                                            )
                                        )
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = playlistTitle,
                                            color = Color.White,
                                            fontSize = 19.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                        if (playlistDesc.isNotBlank()) {
                                            Text(
                                                text = playlistDesc,
                                                color = Color.White.copy(alpha = 0.78f),
                                                fontSize = 13.sp,
                                                lineHeight = 18.sp
                                            )
                                        }
                                        if (res.resolvedYouTubeTracks.isNotEmpty()) {
                                            Button(
                                                onClick = { onPlayAllVibeYouTube(res.resolvedYouTubeTracks) },
                                                shape = RoundedCornerShape(14.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = vibeAccent,
                                                    contentColor = Color.White
                                                ),
                                                modifier = Modifier
                                                    .padding(top = 4.dp)
                                                    .testTag("ai_vibe_play_all_btn")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.PlayArrow,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = copy.aiVibePlayAllQueue,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        } else if (res.matchedLibrarySongs.isNotEmpty()) {
                                            Button(
                                                onClick = {
                                                    onPlayLocalSong(res.matchedLibrarySongs.first(), res.matchedLibrarySongs)
                                                },
                                                shape = RoundedCornerShape(14.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = vibeAccent,
                                                    contentColor = Color.White
                                                ),
                                                modifier = Modifier
                                                    .padding(top = 4.dp)
                                                    .testTag("ai_vibe_play_all_library_btn")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.PlayArrow,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = copy.aiVibePlayAllQueue,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // Playable YouTube Discovery Tracks
                            if (res.resolvedYouTubeTracks.isNotEmpty()) {
                                items(
                                    items = res.resolvedYouTubeTracks,
                                    key = { "vibe_yt_${it.id.ifBlank { it.url }}" },
                                    contentType = { "online_track" }
                                ) { track ->
                                    val isFollowed = followedCanonicalIds.contains(ArtistNormalizer.canonicalArtistId(track.artist))
                                    OnlineTrackRow(
                                        item = track,
                                        allSongs = allSongs,
                                        playerState = playerState,
                                        downloadTasks = downloadTasks,
                                        onPlayLocalSong = onPlayLocalSong,
                                        onPlayOnlineResult = onPlayOnlineResult,
                                        onDownloadResult = onDownloadResult,
                                        onAddOnlineToFavorites = onAddOnlineToFavorites,
                                        onAddToPlaylist = onAddToPlaylist,
                                        onShareLyricCard = onShareLyricCard,
                                        isArtistFollowed = isFollowed,
                                        onToggleFollowArtist = {
                                            onToggleFollowArtist(track.artist, track.thumbnailUrl, "")
                                        },
                                        onArtistClick = if (!ArtistNormalizer.isUnknownArtist(track.artist)) {
                                            { onOpenArtistProfile(track.artist, track.thumbnailUrl) }
                                        } else null
                                    )
                                }
                            } else if (res.matchedLibrarySongs.isNotEmpty()) {
                                items(
                                    items = res.matchedLibrarySongs,
                                    key = { "vibe_lib_${it.id}" },
                                    contentType = { "local_song" }
                                ) { song ->
                                    val isFollowed = followedCanonicalIds.contains(ArtistNormalizer.canonicalArtistId(song.artist))
                                    SongItemRow(
                                        song = song,
                                        isCurrentSong = playerState.currentSong?.id == song.id,
                                        isPlaying = playerState.isPlaying,
                                        onPlayClick = { onPlayLocalSong(song, res.matchedLibrarySongs) },
                                        onFavoriteToggle = { onToggleFavorite(song) },
                                        onAddToPlaylist = { onAddToPlaylist(song) },
                                        onDelete = { onDeleteSong(song) },
                                        onDownload = { onDownloadSong(song) },
                                        onShareLyricCard = { onShareLyricCard(song) },
                                        isArtistFollowed = isFollowed,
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
                            } else {
                                item {
                                    Text(
                                        text = copy.aiVibeEmptyLibraryHint,
                                        color = Color.White.copy(alpha = 0.65f),
                                        fontSize = 13.sp,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 24.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ==================== LOCAL LIBRARY SEARCH ====================
            else -> {
                if (filteredLocalSongs.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = strings.noSearchResults,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 130.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(
                            items = filteredLocalSongs,
                            key = { "local_${it.id}" },
                            contentType = { "local_song" }
                        ) { song ->
                            val isFollowed = followedCanonicalIds.contains(ArtistNormalizer.canonicalArtistId(song.artist))
                            SongItemRow(
                                song = song,
                                isCurrentSong = playerState.currentSong?.id == song.id,
                                isPlaying = playerState.isPlaying,
                                onPlayClick = { onPlayLocalSong(song, filteredLocalSongs) },
                                onFavoriteToggle = { onToggleFavorite(song) },
                                onAddToPlaylist = { onAddToPlaylist(song) },
                                onDelete = { onDeleteSong(song) },
                                onDownload = { onDownloadSong(song) },
                                onShareLyricCard = { onShareLyricCard(song) },
                                isArtistFollowed = isFollowed,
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
}

@Composable
private fun OnlineTrackRow(
    item: YouTubeSearchResult,
    allSongs: List<Song>,
    playerState: PlayerState,
    downloadTasks: Map<String, DownloadTask>,
    onPlayLocalSong: (Song, List<Song>) -> Unit,
    onPlayOnlineResult: (YouTubeSearchResult) -> Unit,
    onDownloadResult: (YouTubeSearchResult) -> Unit,
    onAddOnlineToFavorites: (YouTubeSearchResult) -> Unit,
    onAddToPlaylist: (Song) -> Unit = {},
    onShareLyricCard: (Song) -> Unit = {},
    isArtistFollowed: Boolean = false,
    onToggleFollowArtist: (() -> Unit)? = null,
    onArtistClick: (() -> Unit)? = null
) {
    val strings = appStrings()
    val language = LocalAppLanguage.current
    val copy = rememberUpgradeCopy(language)
    var menuExpanded by remember { mutableStateOf(false) }

    val displayTitle = remember(item.title) {
        item.title.trim().ifBlank { "YouTube Audio" }
    }
    val displayArtist = remember(item.artist, strings.unknownArtist) {
        if (ArtistNormalizer.isUnknownArtist(item.artist)) strings.unknownArtist
        else item.artist.trim()
    }

    val itemYtId = remember(item.url) { AudioDownloadManager.extractYouTubeId(item.url) }
    val existingSong = remember(item, itemYtId, displayTitle, displayArtist, allSongs) {
        allSongs.find { s ->
            itemYtId != null && AudioDownloadManager.extractYouTubeId(s.sourceUrl) == itemYtId
        } ?: allSongs.find { s ->
            AudioDownloadManager.isSameTitle(s.title, displayTitle) &&
                ArtistNormalizer.isSameArtist(s.artist, displayArtist)
        }
    }
    val activeTask = downloadTasks.values.find { task ->
        val taskYtId = AudioDownloadManager.extractYouTubeId(task.url)
        (itemYtId != null && taskYtId == itemYtId) ||
            task.url.equals(item.url, ignoreCase = true)
    }
    val isDownloadingItem = activeTask?.status == DownloadStatus.DOWNLOADING
    val isDownloadedItem = existingSong?.isDownloaded == true || activeTask?.status == DownloadStatus.COMPLETED
    val isCurrent = remember(playerState.currentSong, item.url, itemYtId) {
        val cur = playerState.currentSong
        if (cur == null) false
        else {
            val curYtId = AudioDownloadManager.extractYouTubeId(cur.sourceUrl)
            (itemYtId != null && curYtId == itemYtId) || cur.sourceUrl == item.url
        }
    }
    val isBufferingThis = isCurrent && playerState.isBuffering

    Surface(
        onClick = {
            if (existingSong != null && existingSong.isDownloaded) {
                onPlayLocalSong(existingSong, allSongs)
            } else {
                onPlayOnlineResult(item)
            }
        },
        shape = RoundedCornerShape(14.dp),
        color = if (isCurrent) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.48f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.88f)
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("online_result_${item.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = item.thumbnailUrl,
                    contentDescription = displayTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .size(if (isBufferingThis) 32.dp else 26.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = if (isBufferingThis) 0.72f else 0.55f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (isBufferingThis) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = strings.playSong,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (isCurrent) MaterialTheme.colorScheme.primary else Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                val canOpenArtist = !isBufferingThis && onArtistClick != null && !ArtistNormalizer.isUnknownArtist(item.artist)
                Text(
                    text = if (isBufferingThis) {
                        playerState.streamPreparationStatus?.takeIf { it.isNotBlank() } ?: strings.searchStatusDownloading
                    } else {
                        buildString {
                            append(displayArtist)
                            if (item.duration.isNotBlank()) append(" • ${item.duration}")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontWeight = if (isBufferingThis) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    color = if (isBufferingThis) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (canOpenArtist) {
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onArtistClick?.invoke() }
                            .padding(vertical = 2.dp)
                            .testTag("online_artist_click_${item.id}")
                    } else {
                        Modifier
                    }
                )
            }

            IconButton(
                onClick = { onAddOnlineToFavorites(item) },
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = if (existingSong?.isFavorite == true) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = strings.addToFavorites,
                    tint = if (existingSong?.isFavorite == true) Color(0xFFF43F5E) else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            IconButton(
                onClick = {
                    if (!isDownloadingItem && !isDownloadedItem) {
                        onDownloadResult(item)
                    }
                },
                modifier = Modifier.size(40.dp)
            ) {
                when {
                    isDownloadingItem -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    isDownloadedItem -> {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = strings.downloadedBadge,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    else -> {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = strings.downloadBtn,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            }

            // Three-dots menu for unsaved/saved online tracks
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("online_menu_button_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Options",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp)
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(strings.playSong) },
                        leadingIcon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            if (existingSong != null && existingSong.isDownloaded) {
                                onPlayLocalSong(existingSong, allSongs)
                            } else {
                                onPlayOnlineResult(item)
                            }
                        }
                    )
                    if (!isDownloadedItem) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = strings.downloadBtn,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            enabled = !isDownloadingItem,
                            onClick = {
                                menuExpanded = false
                                onDownloadResult(item)
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (existingSong?.isFavorite == true) strings.removeFromFavorites
                                else strings.addToFavorites
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (existingSong?.isFavorite == true) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = null,
                                tint = if (existingSong?.isFavorite == true) Color(0xFFF43F5E) else MaterialTheme.colorScheme.onSurface
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onAddOnlineToFavorites(item)
                        }
                    )
                    if (onToggleFollowArtist != null && !ArtistNormalizer.isUnknownArtist(item.artist)) {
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
                                    color = if (isArtistFollowed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    fontWeight = if (isArtistFollowed) FontWeight.SemiBold else FontWeight.Normal
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (isArtistFollowed) Icons.Default.Check else Icons.Default.PersonAdd,
                                    contentDescription = null,
                                    tint = if (isArtistFollowed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onToggleFollowArtist()
                            }
                        )
                    }
                    if (existingSong != null) {
                        DropdownMenuItem(
                            text = { Text(strings.addToPlaylist) },
                            leadingIcon = { Icon(Icons.Default.PlaylistAdd, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onAddToPlaylist(existingSong)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(copy.lyricCardShort) },
                            leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onShareLyricCard(existingSong)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchArtistMiniCard(
    artistName: String,
    canonicalId: String,
    fallbackCoverUrl: String,
    isFollowed: Boolean,
    onOpenProfile: (resolvedAvatar: String) -> Unit,
    onToggleFollow: (resolvedAvatar: String) -> Unit
) {
    val strings = appStrings()
    val context = LocalContext.current
    var avatarUrl by remember(artistName, fallbackCoverUrl) {
        mutableStateOf(
            ArtistImageResolver.getInitialArtistPhoto(artistName, fallbackCoverUrl)
        )
    }
    var avatarLoadFailed by remember(avatarUrl) { mutableStateOf(false) }

    LaunchedEffect(artistName, fallbackCoverUrl) {
        if (avatarUrl.isBlank() || avatarLoadFailed || !ArtistImageResolver.isYouTubeAvatarUrl(avatarUrl)) {
            val resolved = ArtistImageResolver.resolveRealArtistPhoto(context, artistName, fallbackCoverUrl)
            if (resolved.isNotBlank()) {
                avatarLoadFailed = false
                avatarUrl = resolved
            }
        }
    }

    Surface(
        onClick = { onOpenProfile(avatarUrl) },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.88f),
        border = BorderStroke(
            1.dp,
            if (isFollowed) MaterialTheme.colorScheme.primary.copy(alpha = 0.52f)
            else Color.White.copy(alpha = 0.08f)
        ),
        modifier = Modifier
            .width(196.dp)
            .testTag("search_artist_card_$canonicalId")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.85f)
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (avatarUrl.isNotBlank() && !avatarLoadFailed) {
                    AsyncImage(
                        model = avatarUrl,
                        contentDescription = artistName,
                        contentScale = ContentScale.Crop,
                        onError = { avatarLoadFailed = true },
                        onSuccess = { avatarLoadFailed = false },
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                    )
                } else {
                    Text(
                        text = artistName.trim().take(1).uppercase(),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = artistName,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Surface(
                    onClick = { onToggleFollow(avatarUrl) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (isFollowed) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("search_follow_artist_$canonicalId")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isFollowed) Icons.Default.Check else Icons.Default.PersonAdd,
                            contentDescription = null,
                            tint = if (isFollowed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (isFollowed) strings.followingBtn else strings.followBtn,
                            color = if (isFollowed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onPrimary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
