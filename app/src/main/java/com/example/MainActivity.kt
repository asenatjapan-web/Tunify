package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.res.painterResource
import com.example.auth.AuthState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.Playlist
import com.example.model.Song
import com.example.service.TunifyNotificationHelper
import com.example.ui.components.AddToPlaylistDialog
import com.example.ui.components.AudioDeviceSelectionSheet
import com.example.ui.components.FloatingWidgetOverlay
import com.example.ui.components.LyricCardModal
import com.example.ui.components.MiniPlayer
import com.example.ui.components.NotificationsInboxScreen
import com.example.ui.screens.AdminConsoleScreen
import com.example.ui.screens.ArtistProfileScreen
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.FollowsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ImportUrlScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.LoginScreen
import com.example.ui.screens.NowPlayingScreen
import com.example.ui.screens.PlaylistDetailScreen
import com.example.ui.screens.SearchScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SharedPlaylistDetailScreen
import com.example.ui.screens.StatsScreen
import com.example.ui.screens.SpotifyPlaylistImportScreen
import com.example.ui.screens.StorageScreen
import com.example.ui.screens.UserProfileScreen
import com.example.ui.theme.TunifyTheme
import com.example.util.AppLanguage
import com.example.util.AppStrings
import com.example.util.ArtistNormalizer
import com.example.util.ColorExtractor
import com.example.util.LocalAppLanguage
import com.example.util.LocalAppStrings
import com.example.util.configureAppCheck
import com.example.viewmodel.MusicViewModel

private enum class MainTab(val route: String) {
    HOME("home"),
    SEARCH("search"),
    FOLLOWS("follows"),
    LIBRARY("library"),
    DOWNLOADS("downloads"),
    SETTINGS("settings")
}

private sealed class OverlayRoute {
    data object None : OverlayRoute()
    data object ImportUrl : OverlayRoute()
    data object SpotifyImport : OverlayRoute()
    data object Storage : OverlayRoute()
    data object Stats : OverlayRoute()
    data object NotificationsInbox : OverlayRoute()
    data object AdminConsole : OverlayRoute()
    data class PlaylistDetail(val playlist: Playlist) : OverlayRoute()
    data class UserProfile(val uid: String) : OverlayRoute()
    data class SharedPlaylistDetail(val playlistId: String, val openInviteOnStart: Boolean = false) : OverlayRoute()
    data class ArtistProfile(val artistName: String, val initialAvatarUrl: String = "") : OverlayRoute()
}

class MainActivity : ComponentActivity() {
    private val widgetOpenNowPlayingSignal = mutableIntStateOf(0)
    private val inboxOpenSignal = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Mandatory Firebase App Check wiring BEFORE setContent, ViewModels, or Firebase operations
        configureAppCheck(this, intent)
        handleWidgetLaunchIntent(intent)
        enableEdgeToEdge()
        setContent {
            TunifyAppRoot(
                widgetOpenSignal = widgetOpenNowPlayingSignal.intValue,
                inboxOpenSignal = inboxOpenSignal.intValue
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWidgetLaunchIntent(intent)
    }

    private fun handleWidgetLaunchIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(
                com.example.widget.TunifyMusicWidgetProvider.EXTRA_OPEN_NOW_PLAYING,
                false
            ) == true
        ) {
            intent.removeExtra(com.example.widget.TunifyMusicWidgetProvider.EXTRA_OPEN_NOW_PLAYING)
            widgetOpenNowPlayingSignal.intValue = widgetOpenNowPlayingSignal.intValue + 1
        }
        if (intent?.getBooleanExtra(TunifyNotificationHelper.EXTRA_OPEN_INBOX, false) == true) {
            intent.removeExtra(TunifyNotificationHelper.EXTRA_OPEN_INBOX)
            intent.removeExtra(TunifyNotificationHelper.EXTRA_OPEN_UPDATES)
            inboxOpenSignal.intValue = inboxOpenSignal.intValue + 1
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TunifyAppRoot(
    widgetOpenSignal: Int = 0,
    inboxOpenSignal: Int = 0,
    viewModel: MusicViewModel = viewModel()
) {
    val context = LocalContext.current
    val appLanguage by viewModel.appLanguage.collectAsStateWithLifecycle()
    val appTheme by viewModel.appTheme.collectAsStateWithLifecycle()
    val strings = remember(appLanguage) { AppStrings.get(appLanguage) }
    val layoutDirection = if (appLanguage == AppLanguage.ARABIC) LayoutDirection.Rtl else LayoutDirection.Ltr

    val userProfile by viewModel.userProfile.collectAsStateWithLifecycle()
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val playerState by viewModel.playerState.collectAsStateWithLifecycle()
    val lyricsState by viewModel.lyricsState.collectAsStateWithLifecycle()
    val allSongs by viewModel.allSongs.collectAsStateWithLifecycle()
    val favoriteSongs by viewModel.favoriteSongs.collectAsStateWithLifecycle()
    val downloadedSongs by viewModel.downloadedSongs.collectAsStateWithLifecycle()
    val recentlyPlayedSongs by viewModel.recentlyPlayedSongs.collectAsStateWithLifecycle()
    val recentlyAddedSongs by viewModel.recentlyAddedSongs.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val followedArtists by viewModel.followedArtists.collectAsStateWithLifecycle()
    val downloadTasks by viewModel.downloadTasks.collectAsStateWithLifecycle()
    val storageStats by viewModel.storageStats.collectAsStateWithLifecycle()
    val audioScanResult by viewModel.audioScanResult.collectAsStateWithLifecycle()
    val deletedSongsCount by viewModel.deletedSongsCount.collectAsStateWithLifecycle()
    val availableAudioDevices by viewModel.availableAudioDevices.collectAsStateWithLifecycle()
    val currentAudioDevice by viewModel.currentAudioDevice.collectAsStateWithLifecycle()
    val currentArtistSpotlight by viewModel.currentArtistSpotlight.collectAsStateWithLifecycle()
    val sleepTimerRemainingMs by viewModel.sleepTimerRemainingMs.collectAsStateWithLifecycle()
    val sleepTimerEndOfTrack by viewModel.sleepTimerEndOfTrack.collectAsStateWithLifecycle()
    val blurredLyricsBackdrop by viewModel.blurredLyricsBackdrop.collectAsStateWithLifecycle()

    val ytSearchResults by viewModel.ytSearchResults.collectAsStateWithLifecycle()
    val isSearchingYt by viewModel.isSearchingYt.collectAsStateWithLifecycle()
    val ytSearchError by viewModel.ytSearchError.collectAsStateWithLifecycle()
    val suggestedOnlineSongs by viewModel.suggestedOnlineSongs.collectAsStateWithLifecycle()
    val isLoadingSuggestions by viewModel.isLoadingSuggestions.collectAsStateWithLifecycle()
    val recentSearches by viewModel.recentSearches.collectAsStateWithLifecycle()

    val analyzedMedia by viewModel.analyzedMedia.collectAsStateWithLifecycle()
    val isAnalyzing by viewModel.isAnalyzing.collectAsStateWithLifecycle()
    val isDownloading by viewModel.isDownloading.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val downloadStatusText by viewModel.downloadStatusText.collectAsStateWithLifecycle()
    val analyzeError by viewModel.analyzeError.collectAsStateWithLifecycle()
    val lastDownloadedSong by viewModel.lastDownloadedSong.collectAsStateWithLifecycle()
    val spotifyImportState by viewModel.spotifyImportState.collectAsStateWithLifecycle()
    val statsSnapshot by viewModel.statsSnapshot.collectAsStateWithLifecycle()
    val aiVibeState by viewModel.aiVibeState.collectAsStateWithLifecycle()
    val vibeSourceMode by viewModel.vibeSourceMode.collectAsStateWithLifecycle()
    val isClearingCloudLibrary by viewModel.isClearingCloudLibrary.collectAsStateWithLifecycle()

    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val broadcasts by viewModel.broadcasts.collectAsStateWithLifecycle()
    val bannerBroadcast by viewModel.bannerBroadcast.collectAsStateWithLifecycle()
    val localPushAlerts by viewModel.localPushAlerts.collectAsStateWithLifecycle()
    val readNotificationIds by viewModel.readNotificationIds.collectAsStateWithLifecycle()
    val unreadNotificationCount by viewModel.unreadNotificationCount.collectAsStateWithLifecycle()
    val friendsState by viewModel.friendsState.collectAsStateWithLifecycle()
    val sharedPlaylists by viewModel.sharedPlaylists.collectAsStateWithLifecycle()
    val activeSharedPlaylist by viewModel.activeSharedPlaylist.collectAsStateWithLifecycle()
    val userProfileDetails by viewModel.userProfileDetails.collectAsStateWithLifecycle()
    val artistProfileState by viewModel.artistProfileState.collectAsStateWithLifecycle()
    val isAdminUser by viewModel.isAdminUser.collectAsStateWithLifecycle()
    val adminActionMessage by viewModel.adminActionMessage.collectAsStateWithLifecycle()
    val isAdminBusy by viewModel.isAdminBusy.collectAsStateWithLifecycle()
    val firestoreReleaseConfig by viewModel.firestoreReleaseConfig.collectAsStateWithLifecycle()

    // Dynamic Cover-Art Ambient Glow palette extracted smoothly on every track change
    val activeSong = playerState.currentSong
    var activeAmbientPalette by remember {
        mutableStateOf(ColorExtractor.deterministicPalette(activeSong?.title ?: "Tunify"))
    }
    LaunchedEffect(activeSong?.id, activeSong?.coverUri, activeSong?.artworkUrl) {
        if (activeSong != null) {
            activeAmbientPalette = ColorExtractor.extractPalette(
                context = context,
                coverUri = activeSong.coverUri ?: activeSong.artworkUrl,
                fallbackSeed = activeSong.title.ifBlank { activeSong.id.toString() }
            )
        }
    }

    // Request runtime audio/notification permissions cleanly (without auto-importing unwanted device tracks)
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // Device scan is strictly opt-in via "Scan Now" so a clean account stays clean
    }

    LaunchedEffect(userProfile.isSignedIn) {
        if (!userProfile.isSignedIn) return@LaunchedEffect
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.READ_MEDIA_AUDIO)
            }
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
            ) {
                needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    TunifyTheme(
        darkTheme = true,
        dynamicColor = false,
        appTheme = appTheme,
        appLanguage = appLanguage
    ) {
        CompositionLocalProvider(
            LocalAppLanguage provides appLanguage,
            LocalAppStrings provides strings,
            LocalLayoutDirection provides layoutDirection
        ) {
            // 1. Clean branded loading splash while verifying the real Firebase Auth session on startup
            if (authState is AuthState.Loading && !userProfile.isSignedIn) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .testTag("auth_loading_splash"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(92.dp)
                                .clip(CircleShape)
                                .border(2.5.dp, MaterialTheme.colorScheme.primary, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.tunify_original_logo),
                                contentDescription = "Tunify",
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(CircleShape)
                            )
                        }
                        Spacer(modifier = Modifier.height(20.dp))
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
                return@CompositionLocalProvider
            }

            // 2. Strict Mandatory Login Gate: ALWAYS show LoginScreen if no valid authenticated Firebase session exists
            val authenticatedUid = (authState as? AuthState.Authenticated)?.user?.uid
            if (authenticatedUid.isNullOrBlank() || !userProfile.isSignedIn) {
                LoginScreen(
                    authState = authState,
                    onContinueWithGoogle = { activity ->
                        viewModel.signInWithGoogle(activity)
                    },
                    onClearError = { viewModel.clearAuthError() }
                )
                return@CompositionLocalProvider
            }

            // 3. Strict Per-User Compose State Isolation via key(authenticatedUid)
            key(authenticatedUid) {
            var currentTab by remember { mutableStateOf(MainTab.HOME) }
            var libraryInitialTab by remember { mutableIntStateOf(0) }
            var followsInitialTab by remember { mutableIntStateOf(0) }
            var overlayRoute by remember { mutableStateOf<OverlayRoute>(OverlayRoute.None) }
            var showNowPlaying by remember { mutableStateOf(false) }
            var showAudioDeviceSheet by remember { mutableStateOf(false) }
            var showFloatingWidget by remember { mutableStateOf(false) }
            var lyricCardTargetSong by remember { mutableStateOf<Song?>(null) }
            var songForPlaylistDialog by remember { mutableStateOf<Song?>(null) }

            val snackbarHostState = remember { SnackbarHostState() }
            val uiScope = rememberCoroutineScope()

            // Open Now Playing automatically when launched from the Home-Screen Widget
            LaunchedEffect(widgetOpenSignal) {
                if (widgetOpenSignal > 0 && playerState.currentSong != null) {
                    showNowPlaying = true
                }
            }

            // Open Notifications Inbox automatically when tapped from an outside System Notification
            LaunchedEffect(inboxOpenSignal) {
                if (inboxOpenSignal > 0) {
                    overlayRoute = OverlayRoute.NotificationsInbox
                }
            }

            // Show player error feedback safely via Snackbar (never while audio is actively playing)
            LaunchedEffect(playerState.errorMessage, playerState.isPlaying) {
                val err = playerState.errorMessage
                if (!err.isNullOrBlank()) {
                    if (!playerState.isPlaying) {
                        snackbarHostState.showSnackbar(
                            message = err,
                            duration = SnackbarDuration.Short
                        )
                    }
                    viewModel.clearError()
                }
            }

            // Handle system Back press across modals, overlays, and tabs
            BackHandler(
                enabled = lyricCardTargetSong != null ||
                    showNowPlaying ||
                    overlayRoute != OverlayRoute.None ||
                    currentTab != MainTab.HOME
            ) {
                when {
                    lyricCardTargetSong != null -> lyricCardTargetSong = null
                    showNowPlaying -> showNowPlaying = false
                    overlayRoute != OverlayRoute.None -> {
                        if (overlayRoute is OverlayRoute.UserProfile) viewModel.closeUserProfile()
                        if (overlayRoute is OverlayRoute.SharedPlaylistDetail) viewModel.closeSharedPlaylist()
                        if (overlayRoute is OverlayRoute.ArtistProfile) viewModel.closeArtistProfile()
                        overlayRoute = OverlayRoute.None
                    }
                    currentTab != MainTab.HOME -> currentTab = MainTab.HOME
                }
            }

            LaunchedEffect(overlayRoute) {
                if (overlayRoute !is OverlayRoute.UserProfile && userProfileDetails != null) {
                    viewModel.closeUserProfile()
                }
                if (overlayRoute !is OverlayRoute.SharedPlaylistDetail && activeSharedPlaylist != null) {
                    viewModel.closeSharedPlaylist()
                }
                if (overlayRoute !is OverlayRoute.ArtistProfile && artistProfileState != null) {
                    viewModel.closeArtistProfile()
                }
            }

            val openArtistProfile: (String, String) -> Unit = { name, avatar ->
                if (name.isNotBlank() && !ArtistNormalizer.isUnknownArtist(name)) {
                    showNowPlaying = false
                    viewModel.openArtistProfile(name, avatar)
                    overlayRoute = OverlayRoute.ArtistProfile(name, avatar)
                }
            }

            val hasActiveTrack = activeSong != null
            val baseSurface = MaterialTheme.colorScheme.background
            val targetBackdropPrimary = if (hasActiveTrack) activeAmbientPalette.primaryGlow else baseSurface
            val targetBackdropSecondary = if (hasActiveTrack) activeAmbientPalette.secondaryGlow else baseSurface
            val animatedBackdropPrimary by animateColorAsState(
                targetValue = targetBackdropPrimary,
                animationSpec = tween(durationMillis = 820, easing = FastOutSlowInEasing),
                label = "appBackdropPrimary"
            )
            val animatedBackdropSecondary by animateColorAsState(
                targetValue = targetBackdropSecondary,
                animationSpec = tween(durationMillis = 820, easing = FastOutSlowInEasing),
                label = "appBackdropSecondary"
            )
            val topWash = lerp(baseSurface, animatedBackdropPrimary, 0.62f)
            val upperMidWash = lerp(baseSurface, animatedBackdropPrimary, 0.36f)
            val midWash = lerp(baseSurface, animatedBackdropSecondary, 0.28f)
            val lowerWash = lerp(baseSurface, animatedBackdropPrimary, 0.12f)
            val radialOneCenterColor = animatedBackdropPrimary.copy(alpha = if (hasActiveTrack) 0.28f else 0.0f)
            val radialOneMidColor = animatedBackdropSecondary.copy(alpha = if (hasActiveTrack) 0.14f else 0.0f)
            val radialTwoColor = animatedBackdropSecondary.copy(alpha = if (hasActiveTrack) 0.20f else 0.0f)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val verticalWash = Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to topWash,
                                0.22f to upperMidWash,
                                0.52f to midWash,
                                0.80f to lowerWash,
                                1.0f to baseSurface
                            )
                        )
                        val radialOne = Brush.radialGradient(
                            colors = listOf(radialOneCenterColor, radialOneMidColor, Color.Transparent),
                            center = androidx.compose.ui.geometry.Offset(size.width * 0.20f, size.height * 0.11f),
                            radius = (size.maxDimension * 0.68f).coerceAtLeast(1f)
                        )
                        val radialTwo = Brush.radialGradient(
                            colors = listOf(radialTwoColor, Color.Transparent),
                            center = androidx.compose.ui.geometry.Offset(size.width * 0.85f, size.height * 0.30f),
                            radius = (size.maxDimension * 0.55f).coerceAtLeast(1f)
                        )
                        onDrawBehind {
                            drawRect(color = baseSurface)
                            drawRect(brush = verticalWash)
                            if (hasActiveTrack) {
                                drawRect(brush = radialOne)
                                drawRect(brush = radialTwo)
                            }
                        }
                    }
            ) {
                Scaffold(
                    containerColor = Color.Transparent,
                    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                    bottomBar = {
                        if (overlayRoute == OverlayRoute.None) {
                            Column(
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                MiniPlayer(
                                    playerState = playerState,
                                    palette = activeAmbientPalette,
                                    playbackPositionMsFlow = viewModel.playbackPositionMs,
                                    onPlayPauseClick = { viewModel.togglePlayPause() },
                                    onNextClick = { viewModel.next() },
                                    onPreviousClick = { viewModel.previous() },
                                    onFavoriteClick = {
                                        playerState.currentSong?.let { viewModel.toggleFavorite(it) }
                                    },
                                    onExpandClick = { showNowPlaying = true }
                                )

                                TunifyBottomNavBar(
                                    currentTab = currentTab,
                                    onSelectTab = { tab ->
                                        if (tab == MainTab.LIBRARY) libraryInitialTab = 0
                                        if (tab == MainTab.FOLLOWS) followsInitialTab = 0
                                        currentTab = tab
                                    },
                                    strings = strings,
                                    backdropGlow = animatedBackdropPrimary,
                                    hasActiveTrack = hasActiveTrack
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        when (val route = overlayRoute) {
                            is OverlayRoute.ImportUrl -> {
                                ImportUrlScreen(
                                    allSongs = allSongs,
                                    analyzedMedia = analyzedMedia,
                                    isAnalyzing = isAnalyzing,
                                    isDownloading = isDownloading,
                                    downloadProgress = downloadProgress,
                                    downloadStatusText = downloadStatusText,
                                    errorMessage = analyzeError,
                                    lastDownloadedSong = lastDownloadedSong,
                                    downloadTasks = downloadTasks,
                                    onDownloadDirectly = { url, format, onDone ->
                                        viewModel.downloadUrlDirectly(url, format, onDone)
                                    },
                                    onAnalyzeUrl = { viewModel.analyzeUrl(it) },
                                    onStartDownload = { analyzed, onDone ->
                                        viewModel.startDownload(analyzed, onDone)
                                    },
                                    onImportLocalAudio = { uri, name, size, onDone ->
                                        viewModel.importFromLocalDevice(uri, name, size, onDone)
                                    },
                                    onPlayDownloadedSong = { song ->
                                        viewModel.playSong(song, allSongs)
                                        overlayRoute = OverlayRoute.None
                                    },
                                    onClearState = { viewModel.clearAnalyzeState() }
                                )
                            }

                            is OverlayRoute.SpotifyImport -> {
                                SpotifyPlaylistImportScreen(
                                    state = spotifyImportState,
                                    onInputUrlChange = { viewModel.updateSpotifyPlaylistInputUrl(it) },
                                    onTargetPlaylistNameChange = { viewModel.updateSpotifyTargetPlaylistName(it) },
                                    onFetchPlaylist = { viewModel.fetchSpotifyPlaylist() },
                                    onToggleTrackSelection = { viewModel.toggleSpotifyTrackSelection(it) },
                                    onSelectAllTracks = { viewModel.selectAllSpotifyTracks(it) },
                                    onStartBatchDownload = { viewModel.startSpotifyBatchDownload() },
                                    onPauseBatchDownload = { viewModel.pauseSpotifyBatchDownload() },
                                    onResumeBatchDownload = { viewModel.resumeSpotifyBatchDownload() },
                                    onCancelBatchDownload = { viewModel.cancelSpotifyBatchDownload() },
                                    onRetryFailedTracks = { viewModel.retryFailedSpotifyTracks() },
                                    onRetrySingleTrack = { viewModel.retrySingleSpotifyTrack(it) },
                                    onOpenFixMatch = { viewModel.openSpotifyFixMatch(it) },
                                    onCloseFixMatch = { viewModel.closeSpotifyFixMatch() },
                                    onFixMatchQueryChange = { viewModel.updateSpotifyFixMatchQuery(it) },
                                    onSearchFixMatch = { viewModel.searchSpotifyFixMatchCandidates() },
                                    onSelectFixMatchCandidate = { trackId, cand ->
                                        viewModel.selectSpotifyFixMatchCandidate(trackId, cand)
                                    },
                                    onOpenCreatedPlaylist = { playlistId ->
                                        val pl = playlists.firstOrNull { it.id == playlistId }
                                        if (pl != null) {
                                            overlayRoute = OverlayRoute.PlaylistDetail(pl)
                                        } else {
                                            libraryInitialTab = 3
                                            currentTab = MainTab.LIBRARY
                                            overlayRoute = OverlayRoute.None
                                        }
                                    },
                                    onResetImport = { viewModel.resetSpotifyBatchImport() },
                                    onBack = { overlayRoute = OverlayRoute.None },
                                    trackProgressFlow = viewModel.spotifyTrackProgress
                                )
                            }

                            is OverlayRoute.Storage -> {
                                StorageScreen(
                                    storageStats = storageStats,
                                    downloadedSongs = downloadedSongs,
                                    audioScanResult = audioScanResult,
                                    deletedSongsCount = deletedSongsCount,
                                    onDeleteSong = { viewModel.deleteSong(it) },
                                    onScanStorage = { viewModel.scanDeviceStorageForAudio(force = true) },
                                    onClearCache = { viewModel.clearStreamCache() },
                                    onClearDeletionRegistry = { viewModel.clearDeletionRegistry() },
                                    onBack = { overlayRoute = OverlayRoute.None }
                                )
                            }

                            is OverlayRoute.Stats -> {
                                StatsScreen(
                                    stats = statsSnapshot,
                                    language = appLanguage,
                                    onBack = { overlayRoute = OverlayRoute.None }
                                )
                            }

                            is OverlayRoute.NotificationsInbox -> {
                                NotificationsInboxScreen(
                                    updateState = updateState,
                                    broadcasts = broadcasts,
                                    localPushAlerts = localPushAlerts,
                                    readIds = readNotificationIds,
                                    unreadCount = unreadNotificationCount,
                                    onMarkRead = { id -> viewModel.markNotificationRead(id) },
                                    onMarkAllRead = { viewModel.markAllNotificationsRead() },
                                    onUpdateNow = {
                                        viewModel.triggerUpdateDownload { msg ->
                                            uiScope.launch {
                                                snackbarHostState.showSnackbar(
                                                    message = msg,
                                                    duration = SnackbarDuration.Short
                                                )
                                            }
                                        }
                                    },
                                    onBack = { overlayRoute = OverlayRoute.None },
                                    isAdminUser = isAdminUser,
                                    onOpenAdminConsole = {
                                        if (isAdminUser) {
                                            overlayRoute = OverlayRoute.AdminConsole
                                        }
                                    }
                                )
                            }

                            is OverlayRoute.AdminConsole -> {
                                AdminConsoleScreen(
                                    isAdminUser = isAdminUser,
                                    broadcasts = broadcasts,
                                    currentReleaseConfig = firestoreReleaseConfig,
                                    isBusy = isAdminBusy,
                                    actionMessage = adminActionMessage,
                                    onPublishBroadcast = { draft, onSuccess ->
                                        viewModel.publishAdminBroadcast(draft, onSuccess)
                                    },
                                    onDeleteBroadcast = { id -> viewModel.deleteAdminBroadcast(id) },
                                    onPublishRelease = { draft, onSuccess ->
                                        viewModel.publishAdminRelease(draft, onSuccess)
                                    },
                                    onDeleteReleaseConfig = {
                                        viewModel.deleteAdminReleaseConfig()
                                    },
                                    onFetchGitHubRelease = { repo, cb ->
                                        viewModel.fetchLatestGitHubReleaseForAdmin(repo, cb)
                                    },
                                    onClearActiveUpdateAlert = {
                                        viewModel.clearActiveUpdateAnnouncement()
                                    },
                                    onClearMessage = { viewModel.clearAdminMessage() },
                                    onBack = { overlayRoute = OverlayRoute.None }
                                )
                            }

                            is OverlayRoute.PlaylistDetail -> {
                                val playlistSongsFlow = remember(route.playlist.id) {
                                    viewModel.getSongsForPlaylist(route.playlist.id)
                                }
                                PlaylistDetailScreen(
                                    playlist = route.playlist,
                                    playlistSongsFlow = playlistSongsFlow,
                                    playerState = playerState,
                                    ownerDisplayName = userProfile.displayName,
                                    onBack = { overlayRoute = OverlayRoute.None },
                                    onPlaySong = { song, queue -> viewModel.playSong(song, queue) },
                                    onTogglePlayPause = { viewModel.togglePlayPause() },
                                    onRemoveSong = { songId -> viewModel.removeSongFromPlaylist(route.playlist.id, songId) },
                                    onDeletePlaylist = {
                                        viewModel.deletePlaylist(route.playlist.id)
                                        overlayRoute = OverlayRoute.None
                                    },
                                    onToggleFavorite = { viewModel.toggleFavorite(it) },
                                    onAddToPlaylist = { songForPlaylistDialog = it },
                                    onDownloadSong = { song -> viewModel.downloadSong(song) },
                                    onDownloadAllSongs = { list ->
                                        val count = viewModel.downloadAllSongs(list)
                                        uiScope.launch {
                                            val msg = if (appLanguage == AppLanguage.ARABIC) {
                                                if (count > 0) "بدأ تحميل $count أغنية..." else "كل الأغاني محملة بالفعل"
                                            } else {
                                                if (count > 0) "Downloading $count tracks..." else "All tracks are already downloaded"
                                            }
                                            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
                                        }
                                    },
                                    onShareAndInviteFriends = { pl, plSongs ->
                                        viewModel.promoteOrSharePlaylist(pl, plSongs) { res ->
                                            res.onSuccess { sp ->
                                                viewModel.openSharedPlaylist(sp.id)
                                                overlayRoute = OverlayRoute.SharedPlaylistDetail(sp.id, openInviteOnStart = true)
                                            }.onFailure { err ->
                                                uiScope.launch {
                                                    snackbarHostState.showSnackbar(
                                                        err.localizedMessage ?: "Failed to share playlist",
                                                        duration = SnackbarDuration.Short
                                                    )
                                                }
                                            }
                                        }
                                    },
                                    followedArtists = followedArtists,
                                    onToggleFollowArtist = { name, avatar, genre ->
                                        viewModel.toggleFollowArtist(name, avatar, genre)
                                    }
                                )
                            }

                            is OverlayRoute.UserProfile -> {
                                val profileState = userProfileDetails ?: com.example.model.UserProfileDetailsState(
                                    targetUid = route.uid,
                                    isOwnProfile = route.uid == userProfile.id,
                                    isLoading = true
                                )
                                UserProfileScreen(
                                    state = profileState,
                                    onBack = {
                                        viewModel.closeUserProfile()
                                        overlayRoute = OverlayRoute.None
                                    },
                                    onSaveOwnProfile = { name, handle, avatar, onRes ->
                                        viewModel.saveOwnProfileEdits(name, handle, avatar, onRes)
                                    },
                                    onPlayTopTrack = { title, artist, coverUrl ->
                                        viewModel.playTrackByMetadata(title, artist, coverUrl)
                                    },
                                    onOpenSharedPlaylist = { sp ->
                                        viewModel.closeUserProfile()
                                        viewModel.openSharedPlaylist(sp.id)
                                        overlayRoute = OverlayRoute.SharedPlaylistDetail(sp.id)
                                    }
                                )
                            }

                            is OverlayRoute.SharedPlaylistDetail -> {
                                val resolvedShared = activeSharedPlaylist
                                    ?: sharedPlaylists.firstOrNull { it.id == route.playlistId }
                                var openInviteTrigger by remember(route.playlistId, route.openInviteOnStart) {
                                    mutableStateOf(route.openInviteOnStart)
                                }
                                if (resolvedShared == null) {
                                    BackHandler {
                                        viewModel.closeSharedPlaylist()
                                        overlayRoute = OverlayRoute.None
                                    }
                                    Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                    }
                                } else {
                                    SharedPlaylistDetailScreen(
                                        sharedPlaylist = resolvedShared,
                                        myUid = userProfile.id,
                                        librarySongs = allSongs,
                                        friends = friendsState.friends,
                                        playerState = playerState,
                                        openInviteImmediately = openInviteTrigger,
                                        onConsumeInviteTrigger = { openInviteTrigger = false },
                                        onBack = {
                                            viewModel.closeSharedPlaylist()
                                            overlayRoute = OverlayRoute.None
                                        },
                                        onPlaySong = { song, queue -> viewModel.playSong(song, queue) },
                                        onTogglePlayPause = { viewModel.togglePlayPause() },
                                        onDownloadSong = { song -> viewModel.downloadSong(song) },
                                        onDownloadAllSongs = { list ->
                                            val count = viewModel.downloadAllSongs(list)
                                            uiScope.launch {
                                                val msg = if (appLanguage == AppLanguage.ARABIC) {
                                                    if (count > 0) "بدأ تحميل $count أغنية..." else "كل الأغاني محملة بالفعل"
                                                } else {
                                                    if (count > 0) "Downloading $count tracks..." else "All tracks are already downloaded"
                                                }
                                                snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
                                            }
                                        },
                                        onInviteFriend = { friend ->
                                            viewModel.inviteFriendToSharedPlaylist(resolvedShared.id, friend) { res ->
                                                uiScope.launch {
                                                    val msg = if (res.isSuccess) {
                                                        if (appLanguage == AppLanguage.ARABIC) "تمت إضافة ${friend.displayName} إلى البلايليست" else "Added ${friend.displayName} to playlist"
                                                    } else {
                                                        res.exceptionOrNull()?.localizedMessage ?: "Invite failed"
                                                    }
                                                    snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
                                                }
                                            }
                                        },
                                        onAddTrack = { song ->
                                            viewModel.addSongToSharedPlaylist(resolvedShared.id, song) { res ->
                                                res.onFailure { err ->
                                                    uiScope.launch {
                                                        snackbarHostState.showSnackbar(
                                                            err.localizedMessage ?: "Failed to add track",
                                                            duration = SnackbarDuration.Short
                                                        )
                                                    }
                                                }
                                            }
                                        },
                                        onRemoveTrack = { trackId ->
                                            viewModel.removeTrackFromSharedPlaylist(resolvedShared.id, trackId)
                                        },
                                        onMoveTrack = { fromIdx, toIdx ->
                                            viewModel.moveTrackInSharedPlaylist(resolvedShared.id, fromIdx, toIdx)
                                        },
                                        onDeleteOrLeavePlaylist = {
                                            viewModel.deleteOrLeaveSharedPlaylist(resolvedShared.id) {
                                                viewModel.closeSharedPlaylist()
                                                overlayRoute = OverlayRoute.None
                                            }
                                        }
                                    )
                                }
                            }

                            is OverlayRoute.ArtistProfile -> {
                                val resolvedState = artistProfileState ?: MusicViewModel.ArtistProfileUiState(
                                    artistName = route.artistName,
                                    avatarUrl = route.initialAvatarUrl,
                                    isLoading = true
                                )
                                val resolvedName = resolvedState.artistName.ifBlank { route.artistName }
                                val isArtistFollowed = remember(followedArtists, resolvedName) {
                                    followedArtists.any { ArtistNormalizer.isSameArtist(it.artistName, resolvedName) }
                                }
                                val avatarForFollow = resolvedState.avatarUrl.ifBlank { route.initialAvatarUrl }
                                ArtistProfileScreen(
                                    state = resolvedState.copy(artistName = resolvedName),
                                    allSongs = allSongs,
                                    playerState = playerState,
                                    downloadTasks = downloadTasks,
                                    isFollowed = isArtistFollowed,
                                    onBack = {
                                        viewModel.closeArtistProfile()
                                        overlayRoute = OverlayRoute.None
                                    },
                                    onToggleFollow = {
                                        viewModel.toggleFollowArtist(resolvedName, avatarForFollow)
                                    },
                                    onPlayTopTracks = {
                                        viewModel.playArtistQueue(
                                            tracks = resolvedState.popularTracks,
                                            localSongs = resolvedState.localSongs,
                                            artistName = resolvedName,
                                            startIndex = 0,
                                            shuffle = false
                                        )
                                    },
                                    onShufflePlay = {
                                        val queue = resolvedState.popularTracks.ifEmpty { resolvedState.latestReleases }
                                        viewModel.playArtistQueue(
                                            tracks = queue,
                                            localSongs = resolvedState.localSongs,
                                            artistName = resolvedName,
                                            startIndex = 0,
                                            shuffle = true
                                        )
                                    },
                                    onPlayTrack = { _, queueTracks, index ->
                                        viewModel.playArtistQueue(
                                            tracks = queueTracks,
                                            localSongs = resolvedState.localSongs,
                                            artistName = resolvedName,
                                            startIndex = index,
                                            shuffle = false
                                        )
                                    },
                                    onPlayLocalSong = { song, queue -> viewModel.playSong(song, queue) },
                                    onDownloadTrack = { track -> viewModel.downloadYouTubeResult(track) },
                                    onToggleFavoriteTrack = { track ->
                                        viewModel.toggleFavoriteForSearchResult(track, resolvedName)
                                    },
                                    onAddTrackToPlaylist = { track ->
                                        songForPlaylistDialog = viewModel.createPlaylistSongPlaceholder(track, resolvedName)
                                    }
                                )
                            }

                            OverlayRoute.None -> {
                                when (currentTab) {
                                    MainTab.HOME -> {
                                        HomeScreen(
                                            userProfile = userProfile,
                                            allSongs = allSongs,
                                            recentlyPlayedSongs = recentlyPlayedSongs,
                                            recentlyAddedSongs = recentlyAddedSongs,
                                            favoriteSongs = favoriteSongs,
                                            downloadedSongs = downloadedSongs,
                                            playerState = playerState,
                                            onPlaySong = { song, queue -> viewModel.playSong(song, queue) },
                                            onToggleFavorite = { viewModel.toggleFavorite(it) },
                                            onAddToPlaylist = { songForPlaylistDialog = it },
                                            onDownloadSong = { song -> viewModel.downloadSong(song) },
                                            onDeleteSong = { viewModel.deleteSong(it) },
                                            onShareLyricCard = { lyricCardTargetSong = it },
                                            onNavigateToImport = { overlayRoute = OverlayRoute.ImportUrl },
                                            onNavigateToDownloads = { currentTab = MainTab.DOWNLOADS },
                                            onNavigateToFavorites = {
                                                libraryInitialTab = 2
                                                currentTab = MainTab.LIBRARY
                                            },
                                            onNavigateToLibrary = {
                                                libraryInitialTab = 0
                                                currentTab = MainTab.LIBRARY
                                            },
                                            onNavigateToSettings = { currentTab = MainTab.SETTINGS },
                                            onOpenStats = { overlayRoute = OverlayRoute.Stats },
                                            unreadNotificationCount = unreadNotificationCount,
                                            updateBannerRelease = updateState.updateAvailable?.takeIf { !updateState.isDismissedForSession },
                                            bannerBroadcast = bannerBroadcast,
                                            onOpenNotifications = { overlayRoute = OverlayRoute.NotificationsInbox },
                                            onOpenFriends = {
                                                followsInitialTab = 2
                                                currentTab = MainTab.FOLLOWS
                                            },
                                            updateDownloading = updateState.isDownloadingApk,
                                            updateDownloadProgress = updateState.downloadProgress,
                                            hasDownloadedApk = !updateState.downloadedApkPath.isNullOrBlank(),
                                            updateDownloadError = updateState.downloadError,
                                            onUpdateNow = {
                                                viewModel.triggerUpdateDownload { msg ->
                                                    uiScope.launch {
                                                        snackbarHostState.showSnackbar(
                                                            message = msg,
                                                            duration = SnackbarDuration.Short
                                                        )
                                                    }
                                                }
                                            },
                                            onDismissUpdateBanner = { viewModel.dismissUpdateBanner() },
                                            onDismissBroadcastBanner = { id -> viewModel.dismissBroadcastBanner(id) },
                                            followedArtists = followedArtists,
                                            onToggleFollowArtist = { name, avatar, genre ->
                                                viewModel.toggleFollowArtist(name, avatar, genre)
                                            },
                                            onOpenArtistProfile = openArtistProfile
                                        )
                                    }

                                    MainTab.SEARCH -> {
                                        SearchScreen(
                                            allSongs = allSongs,
                                            ytSearchResults = ytSearchResults,
                                            suggestedSongs = suggestedOnlineSongs,
                                            isLoadingSuggestions = isLoadingSuggestions,
                                            recentSearches = recentSearches,
                                            isSearchingYt = isSearchingYt,
                                            ytSearchError = ytSearchError,
                                            playerState = playerState,
                                            downloadTasks = downloadTasks,
                                            aiVibeState = aiVibeState,
                                            vibeSourceMode = vibeSourceMode,
                                            onSetVibeSourceMode = { mode -> viewModel.setVibeSourceMode(mode) },
                                            onRunAiVibeSearch = { q, mode -> viewModel.runAiVibeSearch(q, mode) },
                                            onClearAiVibeSearch = { viewModel.clearAiVibeSearch() },
                                            onPlayAllVibeYouTube = { tracks -> viewModel.playAllVibeYouTubeTracks(tracks) },
                                            onLoadSuggestions = { force -> viewModel.loadSuggestedOnlineSongs(force) },
                                            onClearRecentSearches = { viewModel.clearRecentSearches() },
                                            onSearchYouTube = { q, type, debounce ->
                                                viewModel.searchYouTube(q, type, debounce)
                                            },
                                            onClearYouTubeSearch = { viewModel.clearYouTubeSearch() },
                                            onPlayLocalSong = { song, queue -> viewModel.playSong(song, queue) },
                                            onPlayOnlineResult = { result -> viewModel.playYouTubeSearchResult(result) },
                                            onDownloadResult = { result -> viewModel.downloadYouTubeResult(result) },
                                            onAddOnlineToFavorites = { result -> viewModel.addOnlineTrackToFavorites(result) },
                                            onToggleFavorite = { viewModel.toggleFavorite(it) },
                                            onAddToPlaylist = { songForPlaylistDialog = it },
                                            onDownloadSong = { song -> viewModel.downloadSong(song) },
                                            onDeleteSong = { viewModel.deleteSong(it) },
                                            onShareLyricCard = { lyricCardTargetSong = it },
                                            onOpenSpotifyImport = { overlayRoute = OverlayRoute.SpotifyImport },
                                            followedArtists = followedArtists,
                                            onToggleFollowArtist = { name, avatar, genre ->
                                                viewModel.toggleFollowArtist(name, avatar, genre)
                                            },
                                            onOpenArtistProfile = openArtistProfile
                                        )
                                    }

                                    MainTab.FOLLOWS -> {
                                        FollowsScreen(
                                            followedArtists = followedArtists,
                                            allSongs = allSongs,
                                            playerState = playerState,
                                            downloadTasks = downloadTasks,
                                            onToggleFollowArtist = { name, avatar, genre ->
                                                viewModel.toggleFollowArtist(name, avatar, genre)
                                            },
                                            onPlaySong = { song, queue -> viewModel.playSong(song, queue) },
                                            onDownloadTrack = { url, title, artist ->
                                                viewModel.downloadUrlDirectly(
                                                    rawUrl = url,
                                                    format = "mp3",
                                                    expectedTitle = title.takeIf { it.isNotBlank() },
                                                    expectedArtist = artist.takeIf { it.isNotBlank() }
                                                )
                                            },
                                            onSearchArtistSongs = { artistName ->
                                                viewModel.searchArtistSongs(artistName)
                                            },
                                            onPlaySearchResult = { result ->
                                                viewModel.playYouTubeSearchResult(result)
                                            },
                                            onUpdateArtistPhoto = { artistName, photoUrl ->
                                                viewModel.updateArtistPhoto(artistName, photoUrl)
                                            },
                                            initialTab = followsInitialTab,
                                            userProfile = userProfile,
                                            friendsState = friendsState,
                                            onFriendSearchQueryChange = { q -> viewModel.updateFriendSearchQuery(q) },
                                            onSearchFriends = { viewModel.searchFriends() },
                                            onSendFriendRequest = { target -> viewModel.sendFriendRequest(target) },
                                            onAddFriendDirectly = { target -> viewModel.addFriendDirectly(target) },
                                            onAcceptFriendRequest = { req -> viewModel.acceptFriendRequest(req) },
                                            onDeclineOrCancelFriendRequest = { reqId -> viewModel.declineOrCancelFriendRequest(reqId) },
                                            onRemoveFriend = { fUid -> viewModel.removeFriend(fUid) },
                                            onToggleShareListeningStatus = { enabled -> viewModel.setShareListeningStatus(enabled) },
                                            onUpdateFriendHandle = { handle -> viewModel.updateMyHandle(handle) },
                                            onClearFriendFeedback = { viewModel.clearFriendFeedback() },
                                            onOpenUserProfile = { uid ->
                                                viewModel.openUserProfile(uid)
                                                overlayRoute = OverlayRoute.UserProfile(uid)
                                            },
                                            onOpenArtistProfile = openArtistProfile
                                        )
                                    }

                                    MainTab.LIBRARY -> {
                                        LibraryScreen(
                                            allSongs = allSongs,
                                            downloadedSongs = downloadedSongs,
                                            favoriteSongs = favoriteSongs,
                                            playlists = playlists,
                                            playerState = playerState,
                                            audioScanResult = audioScanResult,
                                            initialFilterTab = libraryInitialTab,
                                            onPlaySong = { song, queue -> viewModel.playSong(song, queue) },
                                            onToggleFavorite = { viewModel.toggleFavorite(it) },
                                            onAddToPlaylist = { songForPlaylistDialog = it },
                                            onDownloadSong = { song -> viewModel.downloadSong(song) },
                                            onDeleteSong = { viewModel.deleteSong(it) },
                                            onShareLyricCard = { lyricCardTargetSong = it },
                                            onCreatePlaylist = { name -> viewModel.createPlaylist(name) },
                                            onOpenPlaylist = { playlist -> overlayRoute = OverlayRoute.PlaylistDetail(playlist) },
                                            onOpenSpotifyImport = { overlayRoute = OverlayRoute.SpotifyImport },
                                            onScanStorage = { viewModel.scanDeviceStorageForAudio(force = true) },
                                            followedArtists = followedArtists,
                                            onToggleFollowArtist = { name, avatar, genre ->
                                                viewModel.toggleFollowArtist(name, avatar, genre)
                                            },
                                            sharedPlaylists = sharedPlaylists,
                                            onOpenSharedPlaylist = { sp ->
                                                viewModel.openSharedPlaylist(sp.id)
                                                overlayRoute = OverlayRoute.SharedPlaylistDetail(sp.id)
                                            },
                                            onJoinSharedPlaylistByCode = { code, cb ->
                                                viewModel.joinSharedPlaylistByCode(code) { res ->
                                                    res.onSuccess { sp ->
                                                        viewModel.openSharedPlaylist(sp.id)
                                                        overlayRoute = OverlayRoute.SharedPlaylistDetail(sp.id)
                                                    }
                                                    cb(res)
                                                }
                                            },
                                            onOpenArtistProfile = openArtistProfile
                                        )
                                    }

                                    MainTab.DOWNLOADS -> {
                                        DownloadsScreen(
                                            downloadedSongs = downloadedSongs,
                                            downloadTasks = downloadTasks,
                                            playerState = playerState,
                                            audioScanResult = audioScanResult,
                                            onPlaySong = { song, queue -> viewModel.playSong(song, queue) },
                                            onToggleFavorite = { viewModel.toggleFavorite(it) },
                                            onAddToPlaylist = { songForPlaylistDialog = it },
                                            onDeleteSong = { viewModel.deleteSong(it) },
                                            onNavigateToImport = { overlayRoute = OverlayRoute.ImportUrl },
                                            onScanStorage = { viewModel.scanDeviceStorageForAudio(force = true) },
                                            onClearFailedTasks = { viewModel.clearFailedDownloads() },
                                            onRemoveTask = { taskId -> viewModel.removeDownloadTask(taskId) },
                                            onShareLyricCard = { lyricCardTargetSong = it },
                                            followedArtists = followedArtists,
                                            onToggleFollowArtist = { name, avatar, genre ->
                                                viewModel.toggleFollowArtist(name, avatar, genre)
                                            },
                                            onOpenArtistProfile = openArtistProfile
                                        )
                                    }

                                    MainTab.SETTINGS -> {
                                        SettingsScreen(
                                            userProfile = userProfile,
                                            appLanguage = appLanguage,
                                            appTheme = appTheme,
                                            storageStats = storageStats,
                                            onSelectLanguage = { lang -> viewModel.setAppLanguage(lang) },
                                            onSelectAppTheme = { theme -> viewModel.setAppTheme(theme) },
                                            onUpdateProfile = { name, avatar -> viewModel.updateProfile(name, avatar) },
                                            onSignInWithGoogle = { activity -> viewModel.signInWithGoogle(activity) },
                                            onSignOut = { viewModel.signOut() },
                                            onNavigateToStorage = {
                                                viewModel.refreshStorageStats()
                                                overlayRoute = OverlayRoute.Storage
                                            },
                                            onScanStorage = { viewModel.scanDeviceStorageForAudio(force = true) },
                                            crossfadeSeconds = playerState.crossfadeSeconds,
                                            onChangeCrossfadeSeconds = { sec -> viewModel.setCrossfadeSeconds(sec) },
                                            blurredLyricsBackdrop = blurredLyricsBackdrop,
                                            onToggleBlurredLyricsBackdrop = { enabled -> viewModel.setBlurredLyricsBackdrop(enabled) },
                                            currentSong = playerState.currentSong,
                                            isPlaying = playerState.isPlaying,
                                            isClearingCloudLibrary = isClearingCloudLibrary,
                                            onClearOldCloudLibrary = {
                                                viewModel.clearOldCloudLibrary { removedCount ->
                                                    uiScope.launch {
                                                        snackbarHostState.showSnackbar(
                                                            message = strings.clearOldCloudLibraryDone(removedCount),
                                                            duration = SnackbarDuration.Short
                                                        )
                                                    }
                                                }
                                            },
                                            updateState = updateState,
                                            unreadNotificationCount = unreadNotificationCount,
                                            isAdminUser = isAdminUser,
                                            onCheckForUpdates = { repo ->
                                                viewModel.checkForUpdates(customGitHubRepo = repo, manualCheck = true)
                                            },
                                            onUpdateNow = {
                                                viewModel.triggerUpdateDownload { msg ->
                                                    uiScope.launch {
                                                        snackbarHostState.showSnackbar(
                                                            message = msg,
                                                            duration = SnackbarDuration.Short
                                                        )
                                                    }
                                                }
                                            },
                                            onOpenNotifications = { overlayRoute = OverlayRoute.NotificationsInbox },
                                            onOpenAdminConsole = {
                                                if (isAdminUser) {
                                                    overlayRoute = OverlayRoute.AdminConsole
                                                }
                                            },
                                            onOpenMyProfile = {
                                                viewModel.openUserProfile(userProfile.id)
                                                overlayRoute = OverlayRoute.UserProfile(userProfile.id)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Full-screen Spotify-Style Now Playing Overlay with Dynamic Cover Ambient Glow
                AnimatedVisibility(
                    visible = showNowPlaying && playerState.currentSong != null,
                    enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                    exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
                ) {
                    val currentSongArtist = playerState.currentSong?.artist ?: ""
                    val isArtistFollowed = remember(followedArtists, currentSongArtist) {
                        followedArtists.any { ArtistNormalizer.isSameArtist(it.artistName, currentSongArtist) }
                    }
                    val artistLibrarySongCount = remember(allSongs, currentSongArtist) {
                        allSongs.count { ArtistNormalizer.isSameArtist(it.artist, currentSongArtist) }
                    }
                    NowPlayingScreen(
                        playerState = playerState,
                        lyricsState = lyricsState,
                        palette = activeAmbientPalette,
                        playbackPositionMsFlow = viewModel.playbackPositionMs,
                        isArtistFollowed = isArtistFollowed,
                        artistSpotlight = currentArtistSpotlight,
                        artistLibrarySongCount = artistLibrarySongCount,
                        isFloatingWidgetActive = showFloatingWidget,
                        currentAudioDevice = currentAudioDevice,
                        onAudioOutputClick = {
                            viewModel.refreshAudioDevices()
                            showAudioDeviceSheet = true
                        },
                        onToggleFollowArtist = { artist ->
                            val fallbackArt = playerState.currentSong?.coverUri
                                ?: playerState.currentSong?.artworkUrl
                                ?: ""
                            viewModel.toggleFollowArtist(artist, fallbackArt)
                        },
                        onClose = { showNowPlaying = false },
                        onTogglePlayPause = { viewModel.togglePlayPause() },
                        onNext = { viewModel.next() },
                        onPrevious = { viewModel.previous() },
                        onSeek = { viewModel.seekTo(it) },
                        onToggleShuffle = { viewModel.toggleShuffle() },
                        onToggleRepeat = { viewModel.toggleRepeat() },
                        onToggleFavorite = { viewModel.toggleFavorite(it) },
                        onAddToPlaylist = { songForPlaylistDialog = it },
                        onDownloadSong = { song -> viewModel.downloadSong(song) },
                        onSelectQueueSong = { song -> viewModel.playSong(song, playerState.queue) },
                        onSelectFxMode = { mode -> viewModel.setAudioFxMode(mode) },
                        onReverbIntensityChange = { level -> viewModel.setReverbIntensity(level) },
                        onCrossfadeChange = { sec -> viewModel.setCrossfadeSeconds(sec) },
                        onToggleBassClarity = { enabled -> viewModel.setBassClarityBoost(enabled) },
                        sleepTimerRemainingMs = sleepTimerRemainingMs,
                        sleepTimerEndOfTrack = sleepTimerEndOfTrack,
                        onSetSleepTimerMinutes = { mins -> viewModel.setSleepTimerMinutes(mins) },
                        onSetSleepTimerEndOfTrack = { viewModel.setSleepTimerEndOfTrack() },
                        useBlurredLyricsBackdrop = blurredLyricsBackdrop,
                        onToggleBlurredLyricsBackdrop = { enabled -> viewModel.setBlurredLyricsBackdrop(enabled) },
                        onOpenLyricCard = { song -> lyricCardTargetSong = song },
                        onToggleFloatingWidget = {
                            showFloatingWidget = !showFloatingWidget
                            if (showFloatingWidget) {
                                showNowPlaying = false
                            }
                        },
                        onRetryLyrics = { viewModel.retryLoadLyrics() },
                        onCustomSearchLyrics = { q -> viewModel.searchLyricsCustom(q) },
                        onSearchCandidates = { q -> viewModel.searchLyricsCandidates(q) },
                        onApplyCandidate = { cand -> viewModel.applyLyricsCandidate(cand) },
                        onSaveCustomLyrics = { raw -> viewModel.saveCustomLyrics(raw) },
                        onImportLyricsFromUrl = { url -> viewModel.importLyricsFromUrl(url) },
                        onClearLyrics = { viewModel.clearLyrics() },
                        onOpenArtistProfile = openArtistProfile
                    )
                }

                // Draggable Floating Glass Mini-Widget / Vinyl Bubble Overlay pinned across all screens
                if (showFloatingWidget && playerState.currentSong != null && !showNowPlaying) {
                    FloatingWidgetOverlay(
                        playerState = playerState,
                        palette = activeAmbientPalette,
                        language = appLanguage,
                        playbackPositionMsFlow = viewModel.playbackPositionMs,
                        onTogglePlayPause = { viewModel.togglePlayPause() },
                        onNext = { viewModel.next() },
                        onPrevious = { viewModel.previous() },
                        onCycleFx = { viewModel.cycleAudioFxMode() },
                        onOpenNowPlaying = { showNowPlaying = true },
                        onClose = { showFloatingWidget = false }
                    )
                }

                // Instagram-Ready 9:16 Share Lyric Card Modal
                val lyricCardSong = lyricCardTargetSong
                if (lyricCardSong != null) {
                    val cardPalette = remember(lyricCardSong.id, activeSong?.id, activeAmbientPalette) {
                        if (lyricCardSong.id == activeSong?.id) {
                            activeAmbientPalette
                        } else {
                            ColorExtractor.deterministicPalette(lyricCardSong.title)
                        }
                    }
                    LyricCardModal(
                        song = lyricCardSong,
                        lyricsState = lyricsState,
                        palette = cardPalette,
                        language = appLanguage,
                        onAiSuggestLines = { target -> viewModel.suggestLyricCardLines(target) },
                        onDismiss = { lyricCardTargetSong = null }
                    )
                }

                // Audio Output Device Selection Modal Bottom Sheet
                if (showAudioDeviceSheet) {
                    AudioDeviceSelectionSheet(
                        currentDevice = currentAudioDevice,
                        availableDevices = availableAudioDevices,
                        onSelectDevice = { device ->
                            viewModel.selectAudioOutputDevice(device)
                            showAudioDeviceSheet = false
                        },
                        onOpenBluetoothSettings = {
                            viewModel.openSystemBluetoothSettings()
                        },
                        onDismiss = { showAudioDeviceSheet = false }
                    )
                }

                // Add to Playlist Dialog
                val pendingSong = songForPlaylistDialog
                if (pendingSong != null) {
                    AddToPlaylistDialog(
                        song = pendingSong,
                        playlists = playlists,
                        onAddToPlaylist = { playlistId ->
                            playlistId.toLongOrNull()?.let { id ->
                                viewModel.addSongToPlaylist(id, pendingSong)
                            }
                            songForPlaylistDialog = null
                        },
                        onCreateNewPlaylist = { name ->
                            viewModel.createPlaylist(name)
                        },
                        onDismiss = { songForPlaylistDialog = null }
                    )
                }

                // Auto-resume APK installation when returning from System Unknown App Sources settings
                val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                androidx.compose.runtime.DisposableEffect(lifecycleOwner, updateState.needsInstallPermission) {
                    val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                        if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && updateState.needsInstallPermission) {
                            viewModel.resumePendingApkInstall { msg ->
                                uiScope.launch {
                                    snackbarHostState.showSnackbar(
                                        message = msg,
                                        duration = SnackbarDuration.Short
                                    )
                                }
                            }
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                if (updateState.needsInstallPermission) {
                    com.example.ui.components.InstallPermissionDialog(
                        onOpenSettings = { viewModel.openInstallPermissionSettings() },
                        onDismiss = { viewModel.dismissInstallPermissionPrompt() }
                    )
                }
            }
            }
        }
    }
}

private data class BottomNavEntry(
    val tab: MainTab,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

@Composable
private fun TunifyBottomNavBar(
    currentTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
    strings: AppStrings,
    backdropGlow: Color = Color.Transparent,
    hasActiveTrack: Boolean = false
) {
    val entries = remember(strings) {
        listOf(
            BottomNavEntry(MainTab.HOME, strings.navHome, Icons.Filled.Home, Icons.Outlined.Home),
            BottomNavEntry(MainTab.SEARCH, strings.navSearch, Icons.Filled.Search, Icons.Outlined.Search),
            BottomNavEntry(MainTab.FOLLOWS, strings.navFollows, Icons.Filled.Group, Icons.Outlined.Group),
            BottomNavEntry(MainTab.LIBRARY, strings.navLibrary, Icons.Filled.LibraryMusic, Icons.Outlined.LibraryMusic),
            BottomNavEntry(MainTab.DOWNLOADS, strings.navDownloads, Icons.Filled.DownloadDone, Icons.Outlined.DownloadDone),
            BottomNavEntry(MainTab.SETTINGS, strings.navSettings, Icons.Filled.Settings, Icons.Outlined.Settings)
        )
    }
    val navSurfaceColor = if (hasActiveTrack) {
        lerp(MaterialTheme.colorScheme.background, backdropGlow, 0.16f).copy(alpha = 0.95f)
    } else {
        MaterialTheme.colorScheme.background.copy(alpha = 0.96f)
    }

    // CRITICAL: Keep bottom navigation tab order fixed Left-to-Right (Home on left -> Settings on right)
    // in BOTH Arabic and English so switching language only translates labels without flipping tabs!
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Surface(
            color = navSurfaceColor,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("tunify_bottom_nav_bar")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                HorizontalDivider(
                    thickness = 0.6.dp,
                    color = Color.White.copy(alpha = 0.08f)
                )

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                ) {
                    val isCompactPhone = maxWidth < 380.dp
                    val iconSize = if (isCompactPhone) 20.dp else 22.dp
                    val labelFontSize = if (isCompactPhone) 9.5.sp else 10.5.sp
                    val pillWidth = if (isCompactPhone) 38.dp else 44.dp
                    val pillHeight = if (isCompactPhone) 28.dp else 30.dp

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        entries.forEach { entry ->
                            val isSelected = currentTab == entry.tab
                            val iconTint by animateColorAsState(
                                targetValue = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                animationSpec = tween(durationMillis = 180),
                                label = "navIconTint"
                            )
                            val labelTint by animateColorAsState(
                                targetValue = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.74f),
                                animationSpec = tween(durationMillis = 180),
                                label = "navLabelTint"
                            )
                            val pillColor by animateColorAsState(
                                targetValue = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent,
                                animationSpec = tween(durationMillis = 180),
                                label = "navPillBg"
                            )

                            val interactionSource = remember { MutableInteractionSource() }

                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 54.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(
                                        interactionSource = interactionSource,
                                        indication = ripple(
                                            bounded = true,
                                            color = MaterialTheme.colorScheme.primary
                                        ),
                                        onClick = { onSelectTab(entry.tab) }
                                    )
                                    .semantics {
                                        selected = isSelected
                                        role = Role.Tab
                                    }
                                    .padding(vertical = 4.dp, horizontal = 2.dp)
                                    .testTag("nav_item_${entry.tab.route}")
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .width(pillWidth)
                                        .height(pillHeight)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(pillColor)
                                ) {
                                    Icon(
                                        imageVector = if (isSelected) entry.selectedIcon else entry.unselectedIcon,
                                        contentDescription = entry.label,
                                        tint = iconTint,
                                        modifier = Modifier.size(iconSize)
                                    )
                                }

                                Spacer(modifier = Modifier.height(3.dp))

                                Text(
                                    text = entry.label,
                                    color = labelTint,
                                    fontSize = labelFontSize,
                                    lineHeight = 16.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )

                                Spacer(modifier = Modifier.height(2.dp))

                                Box(
                                    modifier = Modifier
                                        .width(if (isSelected) 16.dp else 0.dp)
                                        .height(2.dp)
                                        .clip(RoundedCornerShape(1.dp))
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent
                                        )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
