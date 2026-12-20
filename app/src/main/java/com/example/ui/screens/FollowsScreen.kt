package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.db.FollowedArtistEntity
import com.example.model.DownloadStatus
import com.example.model.DownloadTask
import com.example.model.FriendRequestModel
import com.example.model.FriendsState
import com.example.model.PlayerState
import com.example.model.PublicUserProfile
import com.example.model.Song
import com.example.model.UserProfile
import com.example.model.YouTubeSearchResult
import com.example.util.ArtistImageResolver
import com.example.util.ArtistNormalizer
import com.example.util.LocalAppLanguage
import com.example.util.appStrings
import com.example.util.rememberSocialUpdateCopy
import com.example.util.rememberUpgradeCopy
import com.example.ui.theme.tabularNums
import kotlinx.coroutines.launch

data class ArtistInfo(
    val name: String,
    val genre: String,
    val avatarUrl: String,
    val followersText: String,
    val isVerified: Boolean = true
)

// Pre-curated Popular Artists catalogue with verified authentic portraits
val curatedPopularArtists = listOf(
    ArtistInfo("عمرو دياب", "موسيقى عربية / بوب مصري", ArtistImageResolver.getInitialArtistPhoto("عمرو دياب"), "12.5M متابع"),
    ArtistInfo("تامر حسني", "بوب عربي / رومانسي", ArtistImageResolver.getInitialArtistPhoto("تامر حسني"), "9.8M متابع"),
    ArtistInfo("شيرين عبد الوهاب", "طرب / بوب مصري", ArtistImageResolver.getInitialArtistPhoto("شيرين عبد الوهاب"), "8.4M متابع"),
    ArtistInfo("محمد حماقي", "بوب / معاصر", ArtistImageResolver.getInitialArtistPhoto("محمد حماقي"), "7.2M متابع"),
    ArtistInfo("ويجز (Wegz)", "تراب مصري / هيب هوب", ArtistImageResolver.getInitialArtistPhoto("ويجز"), "6.5M متابع"),
    ArtistInfo("كايروكي (Cairokee)", "روك مصري / إندي", ArtistImageResolver.getInitialArtistPhoto("كايروكي"), "5.9M متابع"),
    ArtistInfo("أحمد سعد", "شعبي معاصر / بوب", ArtistImageResolver.getInitialArtistPhoto("أحمد سعد"), "4.8M متابع"),
    ArtistInfo("أنغام", "طرب عربي / كلاسيك", ArtistImageResolver.getInitialArtistPhoto("أنغام"), "5.2M متابع"),
    ArtistInfo("أصالة نصري", "طرب شرقي / خليجي", ArtistImageResolver.getInitialArtistPhoto("أصالة نصري"), "6.1M متابع"),
    ArtistInfo("محمد منير", "كينج الأغنية النوبية والمصرية", ArtistImageResolver.getInitialArtistPhoto("محمد منير"), "7.0M متابع"),
    ArtistInfo("بهاء سلطان", "طرب شعبي / بوب مصري", ArtistImageResolver.getInitialArtistPhoto("بهاء سلطان"), "4.5M متابع"),
    ArtistInfo("فيروز", "موسيقى لبنانية / خالدة", ArtistImageResolver.getInitialArtistPhoto("فيروز"), "10M متابع"),
    ArtistInfo("أم كلثوم", "كوكب الشرق / كلاسيك", ArtistImageResolver.getInitialArtistPhoto("أم كلثوم"), "8.5M متابع"),
    ArtistInfo("عبد الحليم حافظ", "العندليب الأسمر", ArtistImageResolver.getInitialArtistPhoto("عبد الحليم حافظ"), "7.9M متابع"),
    ArtistInfo("نانسي عجرم", "بوب عربي / معاصر", ArtistImageResolver.getInitialArtistPhoto("نانسي عجرم"), "9.2M متابع"),
    ArtistInfo("إليسا", "إحساس / رومانسي", ArtistImageResolver.getInitialArtistPhoto("إليسا"), "8.7M متابع"),
    ArtistInfo("ماجد المهندس", "صوت الحب / خليجي", ArtistImageResolver.getInitialArtistPhoto("ماجد المهندس"), "6.8M متابع"),
    ArtistInfo("حسين الجسمي", "موسيقى خليجية / عربية", ArtistImageResolver.getInitialArtistPhoto("حسين الجسمي"), "7.5M متابع"),
    ArtistInfo("كاظم الساهر", "قيصر الغناء العربي", ArtistImageResolver.getInitialArtistPhoto("كاظم الساهر"), "8.0M متابع"),
    ArtistInfo("جورج وسوف", "سلطان الطرب", ArtistImageResolver.getInitialArtistPhoto("جورج وسوف"), "6.2M متابع"),
    ArtistInfo("مروان بابلو", "تراب / راب مصري", ArtistImageResolver.getInitialArtistPhoto("مروان بابلو"), "4.2M متابع"),
    ArtistInfo("مروان موسى", "راب / برودكشن", ArtistImageResolver.getInitialArtistPhoto("مروان موسى"), "3.8M متابع"),
    ArtistInfo("عفروتو", "تراب وسين راب مصري", ArtistImageResolver.getInitialArtistPhoto("عفروتو"), "3.5M متابع"),
    ArtistInfo("سعد لمجرد", "بوب مغربي معاصر", ArtistImageResolver.getInitialArtistPhoto("سعد لمجرد"), "11M متابع"),
    ArtistInfo("الشاب خالد", "ملك الراي الجزائري", ArtistImageResolver.getInitialArtistPhoto("الشاب خالد"), "5.8M متابع"),
    ArtistInfo("The Weeknd", "R&B / Pop Hitmaker", ArtistImageResolver.getInitialArtistPhoto("The Weeknd"), "45M Follower"),
    ArtistInfo("Taylor Swift", "Pop / Country Icon", ArtistImageResolver.getInitialArtistPhoto("Taylor Swift"), "60M Follower"),
    ArtistInfo("Billie Eilish", "Alternative / Pop", ArtistImageResolver.getInitialArtistPhoto("Billie Eilish"), "38M Follower"),
    ArtistInfo("Drake", "Hip Hop / Rap Legend", ArtistImageResolver.getInitialArtistPhoto("Drake"), "52M Follower"),
    ArtistInfo("Eminem", "Hip Hop / Rap Icon", ArtistImageResolver.getInitialArtistPhoto("Eminem"), "42M Follower"),
    ArtistInfo("Ariana Grande", "Pop / R&B Vocalist", ArtistImageResolver.getInitialArtistPhoto("Ariana Grande"), "48M Follower"),
    ArtistInfo("Dua Lipa", "Dance Pop / Disco", ArtistImageResolver.getInitialArtistPhoto("Dua Lipa"), "35M Follower"),
    ArtistInfo("Adele", "Soul / Pop Vocal Powerhouse", ArtistImageResolver.getInitialArtistPhoto("Adele"), "40M Follower"),
    ArtistInfo("Ed Sheeran", "Pop / Acoustic Singer-Songwriter", ArtistImageResolver.getInitialArtistPhoto("Ed Sheeran"), "43M Follower"),
    ArtistInfo("Justin Bieber", "Pop / R&B", ArtistImageResolver.getInitialArtistPhoto("Justin Bieber"), "50M Follower"),
    ArtistInfo("Travis Scott", "Trap / Hip Hop", ArtistImageResolver.getInitialArtistPhoto("Travis Scott"), "36M Follower"),
    ArtistInfo("Coldplay", "Alternative Rock / Pop", ArtistImageResolver.getInitialArtistPhoto("Coldplay"), "39M Follower"),
    ArtistInfo("Rihanna", "Pop / R&B Superstar", ArtistImageResolver.getInitialArtistPhoto("Rihanna"), "55M Follower")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FollowsScreen(
    followedArtists: List<FollowedArtistEntity>,
    allSongs: List<Song>,
    playerState: PlayerState,
    downloadTasks: Map<String, DownloadTask>,
    onToggleFollowArtist: (artistName: String, avatarUrl: String, genre: String) -> Unit,
    onPlaySong: (Song, List<Song>) -> Unit,
    onDownloadTrack: (url: String, title: String, artist: String) -> Unit,
    onSearchArtistSongs: suspend (artistName: String) -> List<YouTubeSearchResult>,
    onPlaySearchResult: (YouTubeSearchResult) -> Unit,
    onUpdateArtistPhoto: (artistName: String, photoUrl: String) -> Unit = { _, _ -> },
    initialTab: Int = 0,
    userProfile: UserProfile = UserProfile(),
    friendsState: FriendsState = FriendsState(),
    onFriendSearchQueryChange: (String) -> Unit = {},
    onSearchFriends: () -> Unit = {},
    onAddFriendDirectly: (PublicUserProfile) -> Unit = {},
    onSendFriendRequest: (PublicUserProfile) -> Unit = {},
    onAcceptFriendRequest: (FriendRequestModel) -> Unit = {},
    onDeclineOrCancelFriendRequest: (String) -> Unit = {},
    onRemoveFriend: (String) -> Unit = {},
    onToggleShareListeningStatus: (Boolean) -> Unit = {},
    onUpdateFriendHandle: (String) -> Unit = {},
    onClearFriendFeedback: () -> Unit = {},
    onOpenUserProfile: (String) -> Unit = {},
    onOpenArtistProfile: ((artistName: String, avatarUrl: String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val strings = appStrings()
    val language = LocalAppLanguage.current
    val copy = rememberUpgradeCopy(language)
    val socialCopy = rememberSocialUpdateCopy(language)
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val uiScope = rememberCoroutineScope()
    var searchQuery by remember { mutableStateOf("") }
    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 2)) } // 0 = Followed, 1 = Discover, 2 = Friends
    LaunchedEffect(initialTab) {
        selectedTab = initialTab.coerceIn(0, 2)
    }
    var activeArtistDetail by remember { mutableStateOf<ArtistInfo?>(null) }
    var artistTopSongs by remember { mutableStateOf<List<YouTubeSearchResult>>(emptyList()) }
    var isLoadingArtistSongs by remember { mutableStateOf(false) }

    val followedCanonicalIds = remember(followedArtists) {
        followedArtists.map { ArtistNormalizer.canonicalArtistId(it.artistName) }.toSet()
    }

    val deduplicatedFollowed = remember(followedArtists) {
        followedArtists.distinctBy { ArtistNormalizer.canonicalArtistId(it.artistName) }
    }

    // Filter artists based on search
    val filteredFollowed = remember(deduplicatedFollowed, searchQuery) {
        if (searchQuery.isBlank()) {
            deduplicatedFollowed
        } else {
            val qCanon = ArtistNormalizer.canonicalArtistId(searchQuery)
            deduplicatedFollowed.filter {
                it.artistName.contains(searchQuery.trim(), ignoreCase = true) ||
                    ArtistNormalizer.canonicalArtistId(it.artistName).contains(qCanon)
            }
        }
    }

    var searchedArtists by remember { mutableStateOf<List<ArtistInfo>>(emptyList()) }

    LaunchedEffect(searchQuery) {
        val query = searchQuery.trim()
        if (query.isNotBlank()) {
            val resolvedPhoto = ArtistImageResolver.resolveRealArtistPhoto(context, query)
            searchedArtists = listOf(
                ArtistInfo(
                    name = query,
                    genre = strings.followsSearchOnlineArtist,
                    avatarUrl = resolvedPhoto,
                    followersText = strings.followsFollowingYou
                )
            )
        } else {
            searchedArtists = emptyList()
        }
    }

    val filteredDiscover = remember(searchQuery, searchedArtists) {
        if (searchQuery.isBlank()) {
            curatedPopularArtists
        } else {
            val qCanon = ArtistNormalizer.canonicalArtistId(searchQuery)
            val curatedMatch = curatedPopularArtists.filter {
                it.name.contains(searchQuery.trim(), ignoreCase = true) ||
                    it.genre.contains(searchQuery.trim(), ignoreCase = true) ||
                    ArtistNormalizer.canonicalArtistId(it.name).contains(qCanon)
            }
            (curatedMatch + searchedArtists).distinctBy { ArtistNormalizer.canonicalArtistId(it.name) }
        }
    }

    // When an artist detail sheet opens, fetch their top songs
    LaunchedEffect(activeArtistDetail) {
        val artist = activeArtistDetail
        if (artist != null) {
            isLoadingArtistSongs = true
            artistTopSongs = emptyList()
            try {
                artistTopSongs = onSearchArtistSongs(artist.name)
            } catch (_: Exception) {}
            isLoadingArtistSongs = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .testTag("follows_screen")
    ) {
        // Header
        Spacer(modifier = Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = if (selectedTab == 2) socialCopy.friendsTabLabel else strings.followsScreenTitle,
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (selectedTab == 2) {
                        socialCopy.friendsHeaderSubtitle(friendsState.friends.size)
                    } else {
                        strings.followsCountSubtitle(deduplicatedFollowed.size)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Search Bar for Artists (hidden on Friends tab which has its own @handle / invite-code search)
        if (selectedTab != 2) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(strings.followsSearchPlaceholder) },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                },
                trailingIcon = {
                    if (searchQuery.isNotBlank()) {
                        IconButton(onClick = {
                            searchQuery = ""
                            focusManager.clearFocus()
                        }) {
                            Icon(Icons.Default.Close, contentDescription = strings.lyricsClearLabel, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = Color.Transparent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_artist_search")
            )

            Spacer(modifier = Modifier.height(12.dp))
        }

        // Tabs (Followed vs Discover vs Friends)
        PrimaryTabRow(
            selectedTabIndex = selectedTab,
            containerColor = Color.Transparent,
            modifier = Modifier.fillMaxWidth()
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = strings.followsTabFollowing(deduplicatedFollowed.size),
                            fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = strings.followsTabDiscover,
                            fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            )
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                modifier = Modifier.testTag("follows_tab_friends"),
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Group, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = socialCopy.friendsTabLabel,
                            fontWeight = if (selectedTab == 2) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1
                        )
                        if (friendsState.incomingRequests.isNotEmpty()) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary
                            ) {
                                Text(
                                    text = friendsState.incomingRequests.size.toString(),
                                    style = MaterialTheme.typography.labelSmall.tabularNums().copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 10.sp
                                    ),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Tab Content
        if (selectedTab == 2) {
            FriendsTabContent(
                userProfile = userProfile,
                friendsState = friendsState,
                onSearchQueryChange = onFriendSearchQueryChange,
                onSearchFriends = onSearchFriends,
                onAddFriendDirectly = onAddFriendDirectly,
                onSendFriendRequest = onSendFriendRequest,
                onAcceptRequest = onAcceptFriendRequest,
                onDeclineOrCancelRequest = onDeclineOrCancelFriendRequest,
                onRemoveFriend = onRemoveFriend,
                onToggleShareListeningStatus = onToggleShareListeningStatus,
                onUpdateHandle = onUpdateFriendHandle,
                onClearFeedback = onClearFriendFeedback,
                onOpenUserProfile = onOpenUserProfile
            )
        } else if (selectedTab == 0) {
            // Followed Artists List
            if (filteredFollowed.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(70.dp)
                        ) {
                            Icon(
                                Icons.Default.PersonAdd,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = if (searchQuery.isNotBlank()) strings.followsEmptySearch else strings.followsEmptyTitle,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = strings.followsEmptyDesc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = { selectedTab = 1 },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(strings.followsExploreBtn)
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 120.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filteredFollowed, key = { ArtistNormalizer.canonicalArtistId(it.artistName) }) { artistEntity ->
                        val artistSongs = remember(allSongs, artistEntity.artistName) {
                            allSongs.filter { ArtistNormalizer.isSameArtist(it.artist, artistEntity.artistName) }
                        }
                        ArtistCard(
                            name = artistEntity.artistName,
                            subtitle = strings.followsArtistSongsCount(artistSongs.size),
                            initialAvatarUrl = artistEntity.avatarUrl.ifBlank { artistSongs.firstOrNull()?.coverUri ?: "" },
                            isFollowed = true,
                            quickPlayContentDescription = copy.quickPlayArtistDesc,
                            onQuickPlay = {
                                if (artistSongs.isNotEmpty()) {
                                    onPlaySong(artistSongs.first(), artistSongs)
                                } else {
                                    uiScope.launch {
                                        val remote = runCatching { onSearchArtistSongs(artistEntity.artistName) }
                                            .getOrDefault(emptyList())
                                        remote.firstOrNull()?.let { onPlaySearchResult(it) }
                                    }
                                }
                            },
                            onToggleFollow = { resolvedAvatar ->
                                onToggleFollowArtist(artistEntity.artistName, resolvedAvatar, artistEntity.genre)
                            },
                            onClick = { resolvedAvatar ->
                                if (onOpenArtistProfile != null) {
                                    onOpenArtistProfile(artistEntity.artistName, resolvedAvatar)
                                } else {
                                    activeArtistDetail = ArtistInfo(
                                        name = artistEntity.artistName,
                                        genre = artistEntity.genre.ifBlank { strings.followsFavoriteArtist },
                                        avatarUrl = resolvedAvatar,
                                        followersText = strings.followsFollowingYou
                                    )
                                }
                            },
                            onPhotoResolved = { resolvedUrl ->
                                onUpdateArtistPhoto(artistEntity.artistName, resolvedUrl)
                            }
                        )
                    }
                }
            }
        } else {
            // Discover Popular Artists List
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 120.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // If user typed a custom artist search that isn't in curated list, show custom search result card
                if (searchQuery.isNotBlank() && filteredDiscover.none { ArtistNormalizer.isSameArtist(it.name, searchQuery) }) {
                    item {
                        val customName = searchQuery.trim()
                        ArtistCard(
                            name = customName,
                            subtitle = strings.followsSearchOnlineArtist,
                            initialAvatarUrl = "",
                            isFollowed = followedCanonicalIds.contains(ArtistNormalizer.canonicalArtistId(customName)),
                            quickPlayContentDescription = copy.quickPlayArtistDesc,
                            onQuickPlay = {
                                uiScope.launch {
                                    val remote = runCatching { onSearchArtistSongs(customName) }
                                        .getOrDefault(emptyList())
                                    remote.firstOrNull()?.let { onPlaySearchResult(it) }
                                }
                            },
                            onToggleFollow = { resolvedAvatar ->
                                onToggleFollowArtist(customName, resolvedAvatar, strings.followsFavoriteArtist)
                            },
                            onClick = { resolvedAvatar ->
                                if (onOpenArtistProfile != null) {
                                    onOpenArtistProfile(customName, resolvedAvatar)
                                } else {
                                    activeArtistDetail = ArtistInfo(
                                        name = customName,
                                        genre = strings.followsFavoriteArtist,
                                        avatarUrl = resolvedAvatar,
                                        followersText = strings.followsSearchOnlineArtist
                                    )
                                }
                            },
                            onPhotoResolved = { resolvedUrl ->
                                onUpdateArtistPhoto(customName, resolvedUrl)
                            }
                        )
                    }
                }

                items(filteredDiscover, key = { it.name }) { artistInfo ->
                    val isFollowed = followedCanonicalIds.contains(ArtistNormalizer.canonicalArtistId(artistInfo.name))
                    val localArtistSongs = remember(allSongs, artistInfo.name) {
                        allSongs.filter { ArtistNormalizer.isSameArtist(it.artist, artistInfo.name) }
                    }
                    ArtistCard(
                        name = artistInfo.name,
                        subtitle = "${artistInfo.genre} • ${artistInfo.followersText}",
                        initialAvatarUrl = artistInfo.avatarUrl,
                        isFollowed = isFollowed,
                        quickPlayContentDescription = copy.quickPlayArtistDesc,
                        onQuickPlay = {
                            if (localArtistSongs.isNotEmpty()) {
                                onPlaySong(localArtistSongs.first(), localArtistSongs)
                            } else {
                                uiScope.launch {
                                    val remote = runCatching { onSearchArtistSongs(artistInfo.name) }
                                        .getOrDefault(emptyList())
                                    remote.firstOrNull()?.let { onPlaySearchResult(it) }
                                }
                            }
                        },
                        onToggleFollow = { resolvedAvatar ->
                            onToggleFollowArtist(artistInfo.name, resolvedAvatar, artistInfo.genre)
                        },
                        onClick = { resolvedAvatar ->
                            if (onOpenArtistProfile != null) {
                                onOpenArtistProfile(artistInfo.name, resolvedAvatar)
                            } else {
                                activeArtistDetail = artistInfo.copy(avatarUrl = resolvedAvatar)
                            }
                        },
                        onPhotoResolved = { resolvedUrl ->
                            onUpdateArtistPhoto(artistInfo.name, resolvedUrl)
                        }
                    )
                }
            }
        }
    }

    // Modal Bottom Sheet: Artist Profile & Top Songs
    activeArtistDetail?.let { artist ->
        val context = LocalContext.current
        val isFollowed = followedCanonicalIds.contains(ArtistNormalizer.canonicalArtistId(artist.name))

        var bottomSheetResolvedPhoto by remember(artist.name, artist.avatarUrl) {
            mutableStateOf(
                if (artist.avatarUrl.isNotBlank() && !artist.avatarUrl.contains("unsplash.com")) artist.avatarUrl
                else ArtistImageResolver.getInitialArtistPhoto(artist.name, artist.avatarUrl)
            )
        }

        LaunchedEffect(artist.name, artist.avatarUrl) {
            if (bottomSheetResolvedPhoto.isBlank() || bottomSheetResolvedPhoto.contains("unsplash.com")) {
                val real = ArtistImageResolver.resolveRealArtistPhoto(context, artist.name, artist.avatarUrl)
                if (real.isNotBlank()) {
                    bottomSheetResolvedPhoto = real
                    onUpdateArtistPhoto(artist.name, real)
                }
            }
        }

        ModalBottomSheet(
            onDismissRequest = { activeArtistDetail = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp)
                    .testTag("artist_detail_sheet")
            ) {
                // Artist Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    var sheetAvatarFailed by remember(bottomSheetResolvedPhoto) { mutableStateOf(false) }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(72.dp)
                    ) {
                        if (bottomSheetResolvedPhoto.isNotBlank() && !sheetAvatarFailed) {
                            AsyncImage(
                                model = bottomSheetResolvedPhoto,
                                contentDescription = artist.name,
                                contentScale = ContentScale.Crop,
                                onError = { sheetAvatarFailed = true },
                                onSuccess = { sheetAvatarFailed = false },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(CircleShape)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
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
                                Text(
                                    text = artist.name.trim().take(1).uppercase(),
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(16.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = artist.name,
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                Icons.Default.Verified,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Text(
                            text = "${artist.genre} • ${artist.followersText}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Button(
                        onClick = { onToggleFollowArtist(artist.name, bottomSheetResolvedPhoto, artist.genre) },
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isFollowed) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primary,
                            contentColor = if (isFollowed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(
                            imageVector = if (isFollowed) Icons.Default.Check else Icons.Default.PersonAdd,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (isFollowed) strings.followingBtn else strings.followBtn)
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Spacer(modifier = Modifier.height(12.dp))

                // Section: Top Hit Songs
                Text(
                    text = strings.followsTopTracksTitle,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )

                Spacer(modifier = Modifier.height(8.dp))

                if (isLoadingArtistSongs) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 2.5.dp)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(strings.followsLoadingTracks, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                } else if (artistTopSongs.isEmpty()) {
                    Text(
                        text = strings.followsTracksHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.height(300.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(artistTopSongs, key = { it.url }) { track ->
                            val isThisDownloading = downloadTasks[track.url]?.status == DownloadStatus.DOWNLOADING
                            val isThisDownloaded = downloadTasks[track.url]?.status == DownloadStatus.COMPLETED ||
                                allSongs.any { it.isDownloaded && (it.sourceUrl == track.url || it.title.equals(track.title, ignoreCase = true)) }
                            var showMenu by remember(track.url) { mutableStateOf(false) }

                            Card(
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier.size(44.dp)
                                    ) {
                                        if (track.thumbnailUrl.isNotBlank()) {
                                            AsyncImage(
                                                model = track.thumbnailUrl,
                                                contentDescription = track.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Icon(Icons.Default.MusicNote, contentDescription = null, modifier = Modifier.padding(10.dp))
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(12.dp))

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = track.title,
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = track.duration.ifBlank { artist.name },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    // Play Button
                                    IconButton(
                                        onClick = { onPlaySearchResult(track) },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.PlayArrow,
                                            contentDescription = strings.playSong,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }

                                    // Download Status / Button
                                    if (isThisDownloading) {
                                        Box(
                                            modifier = Modifier.size(36.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                        }
                                    } else if (isThisDownloaded) {
                                        Box(
                                            modifier = Modifier.size(36.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(Icons.Default.Check, contentDescription = strings.downloadedBadge, tint = MaterialTheme.colorScheme.primary)
                                        }
                                    }

                                    // 3-Dots Menu
                                    Box {
                                        IconButton(
                                            onClick = { showMenu = true },
                                            modifier = Modifier
                                                .size(36.dp)
                                                .testTag("follows_track_menu_${track.id}")
                                        ) {
                                            Icon(
                                                Icons.Default.MoreVert,
                                                contentDescription = "Options",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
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
                                                    onPlaySearchResult(track)
                                                }
                                            )
                                            if (!isThisDownloaded && !isThisDownloading) {
                                                DropdownMenuItem(
                                                    text = { Text(strings.downloadBtn) },
                                                    leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                                                    onClick = {
                                                        showMenu = false
                                                        onDownloadTrack(track.url, track.title, track.artist)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }
}

@Composable
fun ArtistCard(
    name: String,
    subtitle: String,
    initialAvatarUrl: String = "",
    isFollowed: Boolean,
    quickPlayContentDescription: String = "",
    onQuickPlay: (() -> Unit)? = null,
    onToggleFollow: (resolvedAvatar: String) -> Unit,
    onClick: (resolvedAvatar: String) -> Unit,
    onPhotoResolved: (photoUrl: String) -> Unit = {}
) {
    val strings = appStrings()
    val context = LocalContext.current
    var avatarPhoto by remember(name, initialAvatarUrl) {
        mutableStateOf(
            ArtistImageResolver.normalizeAvatarUrl(initialAvatarUrl).ifBlank {
                ArtistImageResolver.getInitialArtistPhoto(name, initialAvatarUrl)
            }
        )
    }
    var avatarLoadFailed by remember(avatarPhoto) { mutableStateOf(false) }

    LaunchedEffect(name, initialAvatarUrl) {
        if (avatarPhoto.isBlank() || avatarLoadFailed || !ArtistImageResolver.isYouTubeAvatarUrl(avatarPhoto)) {
            val resolved = ArtistImageResolver.resolveRealArtistPhoto(context, name, initialAvatarUrl)
            if (resolved.isNotBlank() && resolved != avatarPhoto) {
                avatarLoadFailed = false
                avatarPhoto = resolved
                onPhotoResolved(resolved)
            }
        }
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick(avatarPhoto) }
            .testTag("artist_card_${ArtistNormalizer.canonicalArtistId(name)}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(56.dp)
            ) {
                if (avatarPhoto.isNotBlank() && !avatarLoadFailed) {
                    AsyncImage(
                        model = avatarPhoto,
                        contentDescription = name,
                        contentScale = ContentScale.Crop,
                        onError = { avatarLoadFailed = true },
                        onSuccess = { avatarLoadFailed = false },
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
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
                        Text(
                            text = name.trim().take(1).uppercase(),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        Icons.Default.Verified,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp)
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (onQuickPlay != null) {
                IconButton(
                    onClick = onQuickPlay,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("artist_quick_play_${ArtistNormalizer.canonicalArtistId(name)}")
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = quickPlayContentDescription.ifBlank { strings.playSong },
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            OutlinedButton(
                onClick = { onToggleFollow(avatarPhoto) },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = if (isFollowed) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.primary
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.testTag("artist_follow_btn_${ArtistNormalizer.canonicalArtistId(name)}")
            ) {
                Icon(
                    imageVector = if (isFollowed) Icons.Default.Check else Icons.Default.PersonAdd,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (isFollowed) strings.followingBtn else strings.followBtn,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
