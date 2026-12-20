package com.example.viewmodel

import android.app.Application
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.db.AppDatabase
import com.example.data.repository.MusicRepository
import com.example.download.AnalyzedMedia
import com.example.download.AudioDownloadManager
import com.example.download.YouTubeSearchEngine
import com.example.model.DownloadStatus
import com.example.model.DownloadTask
import com.example.model.MusicResultType
import com.example.model.PlayerState
import com.example.model.Playlist
import com.example.model.RepeatMode
import com.example.model.Song
import com.example.model.StorageStats
import com.example.model.UserProfile
import com.example.model.YouTubeSearchResult
import com.example.player.AudioPlayerEngine
import com.example.service.MediaPlaybackService
import com.example.util.DatabasePurgeHelper
import com.example.auth.AuthState
import com.example.auth.FirebaseAuthManager
import com.example.data.firebase.FirestoreSyncManager
import com.google.firebase.auth.FirebaseUser
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.IBinder
import android.util.Log
import com.example.model.LyricsState
import com.example.data.lyrics.LyricsService
import com.example.model.AudioScanResult
import com.example.service.AudioScannerService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

class MusicViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext
    private val database = AppDatabase.getDatabase(context)
    val repository = MusicRepository(database)
    val firestoreSync = FirestoreSyncManager(context)
    private val downloadManager = AudioDownloadManager(context, repository)
    private val youTubeSearchEngine = YouTubeSearchEngine()
    private val lyricsService = LyricsService(context)
    private val statsService = com.example.service.StatsService.getInstance(context)
    private val aiVibeService = com.example.service.AiVibeService(youTubeSearchEngine)

    val statsSnapshot: StateFlow<com.example.service.ListeningStatsSnapshot> = statsService.statsFlow

    sealed interface AiVibeUiState {
        data object Idle : AiVibeUiState
        data object Loading : AiVibeUiState
        data class Success(val result: com.example.service.AiVibePlaylistResult) : AiVibeUiState
        data class Error(val message: String) : AiVibeUiState
    }

    private val _aiVibeState = MutableStateFlow<AiVibeUiState>(AiVibeUiState.Idle)
    val aiVibeState: StateFlow<AiVibeUiState> = _aiVibeState.asStateFlow()

    private val _vibeSourceMode = MutableStateFlow(com.example.service.VibeSourceMode.YOUTUBE_DISCOVERY)
    val vibeSourceMode: StateFlow<com.example.service.VibeSourceMode> = _vibeSourceMode.asStateFlow()

    private var aiVibeJob: Job? = null

    private val _lyricsState = MutableStateFlow(LyricsState())
    val lyricsState: StateFlow<LyricsState> = _lyricsState.asStateFlow()
    private var lyricsFetchJob: Job? = null
    private val lyricsRequestId = java.util.concurrent.atomic.AtomicLong(0L)

    private val _playerState = MutableStateFlow(PlayerState())
    val playerState: StateFlow<PlayerState> = _playerState.asStateFlow()
    private val _playbackPositionMs = MutableStateFlow(0L)
    val playbackPositionMs: StateFlow<Long> = _playbackPositionMs.asStateFlow()
    private var onlineStreamJob: Job? = null
    private val onlineStreamRequestId = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile
    private var isResolvingOnlineStream: Boolean = false

    // Artist Spotlight for Now Playing "About the Artist" card
    private val _currentArtistSpotlight = MutableStateFlow<YouTubeSearchEngine.ArtistSpotlightInfo?>(null)
    val currentArtistSpotlight: StateFlow<YouTubeSearchEngine.ArtistSpotlightInfo?> = _currentArtistSpotlight.asStateFlow()
    private var artistSpotlightJob: Job? = null
    private var lastSpotlightArtistKey: String? = null

    // Full Spotify-style Artist Profile state
    data class ArtistProfileUiState(
        val artistName: String = "",
        val avatarUrl: String = "",
        val isVerified: Boolean = false,
        val subscriberCountText: String? = null,
        val bioSnippet: String? = null,
        val isLoading: Boolean = true,
        val popularTracks: List<YouTubeSearchResult> = emptyList(),
        val latestReleases: List<YouTubeSearchResult> = emptyList(),
        val latestSingle: YouTubeSearchResult? = null,
        val localSongs: List<Song> = emptyList()
    )

    private val _artistProfileState = MutableStateFlow<ArtistProfileUiState?>(null)
    val artistProfileState: StateFlow<ArtistProfileUiState?> = _artistProfileState.asStateFlow()
    private var artistProfileJob: Job? = null

    // Sleep Timer State
    private val _sleepTimerRemainingMs = MutableStateFlow<Long?>(null)
    val sleepTimerRemainingMs: StateFlow<Long?> = _sleepTimerRemainingMs.asStateFlow()
    private val _sleepTimerEndOfTrack = MutableStateFlow(false)
    val sleepTimerEndOfTrack: StateFlow<Boolean> = _sleepTimerEndOfTrack.asStateFlow()
    private var sleepTimerJob: Job? = null

    // Blurred Album Art Lyrics Backdrop preference
    private val settingsPrefs = context.getSharedPreferences("tunify_settings", Context.MODE_PRIVATE)
    private val _blurredLyricsBackdrop = MutableStateFlow(
        settingsPrefs.getBoolean("blurred_lyrics_backdrop", false)
    )
    val blurredLyricsBackdrop: StateFlow<Boolean> = _blurredLyricsBackdrop.asStateFlow()

    fun setBlurredLyricsBackdrop(enabled: Boolean) {
        _blurredLyricsBackdrop.value = enabled
        settingsPrefs.edit().putBoolean("blurred_lyrics_backdrop", enabled).apply()
    }

    private val _analyzedMedia = MutableStateFlow<AnalyzedMedia?>(null)
    val analyzedMedia: StateFlow<AnalyzedMedia?> = _analyzedMedia.asStateFlow()

    private val _isAnalyzing = MutableStateFlow(false)
    val isAnalyzing: StateFlow<Boolean> = _isAnalyzing.asStateFlow()

    private val _isDownloading = MutableStateFlow(false)
    val isDownloading: StateFlow<Boolean> = _isDownloading.asStateFlow()

    private val _downloadProgress = MutableStateFlow(0f)
    val downloadProgress: StateFlow<Float> = _downloadProgress.asStateFlow()

    private val _downloadStatusText = MutableStateFlow("")
    val downloadStatusText: StateFlow<String> = _downloadStatusText.asStateFlow()

    private val _analyzeError = MutableStateFlow<String?>(null)
    val analyzeError: StateFlow<String?> = _analyzeError.asStateFlow()

    private val _lastDownloadedSong = MutableStateFlow<Song?>(null)
    val lastDownloadedSong: StateFlow<Song?> = _lastDownloadedSong.asStateFlow()

    // Spotify Playlist Importer & Controlled Batch Download Queue State
    private val _spotifyImportState = MutableStateFlow(com.example.model.SpotifyPlaylistImportState())
    val spotifyImportState: StateFlow<com.example.model.SpotifyPlaylistImportState> = _spotifyImportState.asStateFlow()
    private val _spotifyTrackProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val spotifyTrackProgress: StateFlow<Map<String, Float>> = _spotifyTrackProgress.asStateFlow()
    private var spotifyFetchJob: Job? = null
    private var spotifyBatchJob: Job? = null
    private var spotifyFixSearchJob: Job? = null
    private val spotifySingleFixJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val spotifyPlaylistCreateMutex = Mutex()
    private val isSpotifyBatchPaused = MutableStateFlow(false)

    // YouTube Search State
    private val _ytSearchResults = MutableStateFlow<List<YouTubeSearchResult>>(emptyList())
    val ytSearchResults: StateFlow<List<YouTubeSearchResult>> = _ytSearchResults.asStateFlow()

    private val _isSearchingYt = MutableStateFlow(false)
    val isSearchingYt: StateFlow<Boolean> = _isSearchingYt.asStateFlow()

    private val _ytSearchError = MutableStateFlow<String?>(null)
    val ytSearchError: StateFlow<String?> = _ytSearchError.asStateFlow()

    // Spotify-style live suggested online songs for Search screen
    private val _suggestedOnlineSongs = MutableStateFlow<List<YouTubeSearchResult>>(emptyList())
    val suggestedOnlineSongs: StateFlow<List<YouTubeSearchResult>> = _suggestedOnlineSongs.asStateFlow()

    private val _isLoadingSuggestions = MutableStateFlow(false)
    val isLoadingSuggestions: StateFlow<Boolean> = _isLoadingSuggestions.asStateFlow()

    private val _recentSearches = MutableStateFlow<List<String>>(emptyList())
    val recentSearches: StateFlow<List<String>> = _recentSearches.asStateFlow()

    // Firebase Authentication Manager
    val authManager = FirebaseAuthManager(context)
    val authState: StateFlow<AuthState> = authManager.authState

    private val prefs = context.getSharedPreferences("user_profile_prefs", Context.MODE_PRIVATE)

    private val _appLanguage = MutableStateFlow(
        when (prefs.getString("app_language", "ar")) {
            "en" -> com.example.util.AppLanguage.ENGLISH
            else -> com.example.util.AppLanguage.ARABIC
        }
    )
    val appLanguage: StateFlow<com.example.util.AppLanguage> = _appLanguage.asStateFlow()

    private val socialRepo = com.example.data.firebase.SocialAndBroadcastRepository(context)
    private val sharedPlaylistRepo = com.example.data.firebase.SharedPlaylistRepository(context)
    private val inboxStore = com.example.service.NotificationInboxStore(context)
    private val socialCoordinator = SocialAndUpdateCoordinator(
        context = context,
        scope = viewModelScope,
        socialRepo = socialRepo,
        sharedPlaylistRepo = sharedPlaylistRepo,
        inboxStore = inboxStore,
        languageFlow = _appLanguage
    )

    val updateState: StateFlow<com.example.model.AppUpdateCheckState> = socialCoordinator.updateState
    val broadcasts: StateFlow<List<com.example.model.BroadcastNotification>> = socialCoordinator.broadcasts
    val bannerBroadcast: StateFlow<com.example.model.BroadcastNotification?> = socialCoordinator.bannerBroadcast
    val localPushAlerts: StateFlow<List<com.example.model.LocalPushAlert>> = socialCoordinator.localPushAlerts
    val readNotificationIds: StateFlow<Set<String>> = socialCoordinator.readNotificationIds
    val unreadNotificationCount: StateFlow<Int> = socialCoordinator.unreadNotificationCount
    val friendsState: StateFlow<com.example.model.FriendsState> = socialCoordinator.friendsState
    val sharedPlaylists: StateFlow<List<com.example.model.SharedPlaylist>> = socialCoordinator.sharedPlaylists
    val activeSharedPlaylist: StateFlow<com.example.model.SharedPlaylist?> = socialCoordinator.activeSharedPlaylist
    val userProfileDetails: StateFlow<com.example.model.UserProfileDetailsState?> = socialCoordinator.userProfileDetails
    val isAdminUser: StateFlow<Boolean> = socialCoordinator.isAdminUser
    val adminActionMessage: StateFlow<String?> = socialCoordinator.adminActionMessage
    val isAdminBusy: StateFlow<Boolean> = socialCoordinator.isAdminBusy
    val firestoreReleaseConfig: StateFlow<com.example.model.AppReleaseInfo?> = socialCoordinator.firestoreRelease

    fun setAppLanguage(language: com.example.util.AppLanguage) {
        _appLanguage.value = language
        prefs.edit().putString("app_language", language.code).apply()
        com.example.widget.TunifyMusicWidgetProvider.syncWidgetFromBridge(context)
    }

    private val _appTheme = MutableStateFlow(
        com.example.ui.theme.TunifyAppTheme.fromStorageKey(
            prefs.getString("app_theme", com.example.ui.theme.TunifyAppTheme.ROYAL_VIOLET.storageKey)
        )
    )
    val appTheme: StateFlow<com.example.ui.theme.TunifyAppTheme> = _appTheme.asStateFlow()

    fun setAppTheme(theme: com.example.ui.theme.TunifyAppTheme) {
        _appTheme.value = theme
        prefs.edit().putString("app_theme", theme.storageKey).apply()
        com.example.widget.WidgetStateBridge.saveTheme(context, theme)
        com.example.widget.TunifyMusicWidgetProvider.syncWidgetFromBridge(context)
    }

    // User Profile State — strictly backed by real Firebase Auth session (NEVER bypass via stale prefs or guest mode)
    private val _userProfile = MutableStateFlow(
        if (authManager.currentUser != null) {
            authManager.getUserProfile()
        } else {
            UserProfile(
                id = "",
                displayName = "Tunify",
                email = "",
                avatarUri = null,
                isSignedIn = false,
                isGoogleUser = false,
                hasCompletedOnboarding = false
            )
        }
    )
    val userProfile: StateFlow<UserProfile> = _userProfile.asStateFlow()
    private var lastSyncedUserId: String? = null

    // Online/Offline Network Monitor
    private val _isOnline = MutableStateFlow(true)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _storageStats = MutableStateFlow(StorageStats())
    val storageStats: StateFlow<StorageStats> = _storageStats.asStateFlow()

    private val _isClearingCloudLibrary = MutableStateFlow(false)
    val isClearingCloudLibrary: StateFlow<Boolean> = _isClearingCloudLibrary.asStateFlow()

    // Device Storage Audio Scanner State
    val audioScanResult: StateFlow<AudioScanResult> = AudioScannerService.scanResult

    // Real data flows from Room database
    val allSongs: StateFlow<List<Song>> = repository.allSongs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val favoriteSongs: StateFlow<List<Song>> = repository.favoriteSongs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadedSongs: StateFlow<List<Song>> = repository.downloadedSongs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentlyPlayedSongs: StateFlow<List<Song>> = repository.recentlyPlayed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentlyAddedSongs: StateFlow<List<Song>> = repository.recentlyAdded
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlists: StateFlow<List<Playlist>> = repository.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val followedArtists = repository.followedArtists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val deletedSongs = repository.deletedSongs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val deletedSongsCount = repository.deletedSongsCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    fun clearDeletionRegistry() {
        viewModelScope.launch(Dispatchers.IO) {
            repository.clearDeletionRegistry()
        }
    }

    val newFromFollowedArtists: StateFlow<List<Song>> = kotlinx.coroutines.flow.combine(
        repository.allSongs,
        repository.followedArtists
    ) { songs, artists ->
        if (artists.isEmpty()) emptyList()
        else songs.filter { song ->
            artists.any { followed ->
                com.example.util.ArtistNormalizer.isSameArtist(song.artist, followed.artistName)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadTasks: StateFlow<Map<String, DownloadTask>> = downloadManager.activeTasksFlow

    // Audio Output Device Routing Manager (shared singleton across Service & ViewModel)
    val audioRoutingManager = com.example.util.AudioRoutingManager.getInstance(context)
    val availableAudioDevices: StateFlow<List<com.example.model.AudioOutputDevice>> = audioRoutingManager.availableDevices
    val currentAudioDevice: StateFlow<com.example.model.AudioOutputDevice> = audioRoutingManager.currentDevice

    private val routingDeviceListener: (android.media.AudioDeviceInfo?) -> Unit = { deviceInfo ->
        audioPlayerEngine.setPreferredAudioDevice(deviceInfo)
    }

    fun selectAudioOutputDevice(device: com.example.model.AudioOutputDevice) {
        audioRoutingManager.selectAudioDevice(device)
        val info = audioRoutingManager.selectedDeviceInfo.value
        mediaService?.syncPreferredAudioDevice(info)
        audioPlayerEngine.setPreferredAudioDevice(info)
    }

    fun openSystemBluetoothSettings() {
        audioRoutingManager.openSystemBluetoothSettings()
    }

    fun refreshAudioDevices() {
        audioRoutingManager.refreshDevices()
    }

    private var mediaService: MediaPlaybackService? = null
    private var isBoundToMediaService = false
    private var serviceStateCollectJob: kotlinx.coroutines.Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val inFlightDownloads = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private val mediaServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? MediaPlaybackService.MediaPlaybackBinder
            mediaService = binder?.getService()
            isBoundToMediaService = true

            // CRITICAL FIX 5: Ensure fallback AudioPlayerEngine is stopped immediately so two songs NEVER play together
            audioPlayerEngine.stop()

            // Sync preferred device (null by default -> automatic USAGE_MEDIA BT/Wired routing)
            mediaService?.syncPreferredAudioDevice(audioRoutingManager.selectedDeviceInfo.value)
            mediaService?.setStopAfterCurrentTrack(_sleepTimerEndOfTrack.value)

            mediaService?.let { svc ->
                svc.setPlaybackCallbacks(
                    onSongStarted = { song ->
                        refreshArtistSpotlightFor(song.artist)
                        viewModelScope.launch(Dispatchers.IO) {
                            repository.recordPlayback(song.id)
                            refreshStorageStats()
                        }
                    },
                    onSongFinished = {
                        if (_sleepTimerEndOfTrack.value) {
                            _sleepTimerEndOfTrack.value = false
                            _sleepTimerRemainingMs.value = null
                        }
                    }
                )

                // Cancel any previous collector on reconnect to prevent duplicate collectors
                serviceStateCollectJob?.cancel()
                serviceStateCollectJob = viewModelScope.launch {
                    svc.playerState.collect { svcState ->
                        // Never let stale playback ticks from the previous track overwrite
                        // the immediate loading/buffering UI of a newly selected online track.
                        if (isResolvingOnlineStream) return@collect
                        _playbackPositionMs.value = svcState.currentPositionMs
                        val normalizedState = if (svcState.currentPositionMs != 0L) {
                            svcState.copy(currentPositionMs = 0L)
                        } else {
                            svcState
                        }
                        val prevState = _playerState.value
                        if (normalizedState != prevState) {
                            val previousSongId = prevState.currentSong?.id
                            _playerState.value = normalizedState
                            if (normalizedState.currentSong != null && normalizedState.currentSong.id != previousSongId) {
                                loadLyricsForSong(normalizedState.currentSong)
                                refreshArtistSpotlightFor(normalizedState.currentSong.artist)
                            }
                        }
                    }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceStateCollectJob?.cancel()
            serviceStateCollectJob = null
            mediaService = null
            isBoundToMediaService = false
        }
    }

    private val audioPlayerEngine = AudioPlayerEngine(
        context = context,
        scope = viewModelScope,
        onStateUpdated = { isPlaying, positionMs, durationMs ->
            if (mediaService == null) {
                _playbackPositionMs.value = positionMs
                val current = _playerState.value
                val nextDuration = if (durationMs > 0L) durationMs else current.durationMs
                if (current.isPlaying != isPlaying || current.durationMs != nextDuration) {
                    _playerState.update { c ->
                        c.copy(
                            isPlaying = isPlaying,
                            durationMs = if (durationMs > 0L) durationMs else c.durationMs
                        )
                    }
                }
            }
        },
        onSongFinished = {
            if (mediaService == null) {
                handleSongCompletion()
            }
        },
        onError = { errorMsg ->
            if (mediaService == null) {
                _playerState.update { it.copy(isPlaying = false, errorMessage = errorMsg) }
            }
        }
    )

    init {
        audioRoutingManager.addRouteChangedListener(routingDeviceListener)
        audioPlayerEngine.setPreferredAudioDevice(audioRoutingManager.selectedDeviceInfo.value)
        try {
            val fxPrefs = context.getSharedPreferences("tunify_audio_fx_prefs", Context.MODE_PRIVATE)
            val initMode = runCatching {
                com.example.model.AudioFxMode.valueOf(
                    fxPrefs.getString("fx_mode", com.example.model.AudioFxMode.NORMAL.name)
                        ?: com.example.model.AudioFxMode.NORMAL.name
                )
            }.getOrDefault(com.example.model.AudioFxMode.NORMAL)
            val initReverb = fxPrefs.getFloat("reverb_intensity", 0.30f).coerceIn(0f, 1f)
            val initCrossfade = fxPrefs.getInt("crossfade_seconds", 3).coerceIn(0, 8)
            val initBass = fxPrefs.getBoolean("bass_clarity_boost", false)
            _playerState.update {
                it.copy(
                    fxMode = initMode,
                    reverbIntensity = initReverb,
                    crossfadeSeconds = initCrossfade,
                    bassClarityBoost = initBass
                )
            }
            audioPlayerEngine.setAudioFx(initMode, initReverb, initBass)
        } catch (_: Exception) {}
        try {
            val serviceIntent = Intent(context, MediaPlaybackService::class.java)
            context.bindService(serviceIntent, mediaServiceConnection, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) {
            Log.w("MusicViewModel", "Could not bind MediaPlaybackService", e)
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Purge any legacy seeded demo audio so accounts stay 100% clean
                DatabasePurgeHelper.purgeSampleSongsIfAny(context, repository)
                // Migrate any legacy private files to real public Music/Tunify storage (survives uninstall)
                com.example.util.PublicMusicStorageHelper.migratePrivateFilesToPublicStorage(context, repository)
                // Strict On-Device Integrity Check: purge any ghost/un-downloaded rows with no real file on this device
                verifyOnDeviceLibraryIntegrity()
                // Clean up any existing duplicate songs
                repository.cleanupDuplicateSongs()
                refreshStorageStats()
            } catch (e: Exception) {
                Log.e("MusicViewModel", "Error during startup housekeeping", e)
            }
        }

        // Live 1-second listening stats ticker (counts a play after 15 seconds per Tunify Wrapped spec)
        viewModelScope.launch(Dispatchers.Default) {
            while (true) {
                kotlinx.coroutines.delay(1000L)
                val st = _playerState.value
                val song = st.currentSong
                if (st.isPlaying && !isResolvingOnlineStream && song != null && _userProfile.value.isSignedIn) {
                    statsService.recordListeningTick(song, 1L)
                }
            }
        }

        // Sync live playing status to Friends directory whenever active track/play state changes
        viewModelScope.launch {
            _playerState.collect { st ->
                if (!isResolvingOnlineStream) {
                    socialCoordinator.onPlaybackChanged(st.currentSong, st.isPlaying)
                }
            }
        }

        // Sync public listening summary stats & followed artists safely to user_directory/{uid}
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                statsSnapshot,
                followedArtists,
                friendsState
            ) { stats, artists, fState ->
                Triple(stats, artists, fState.friends.size)
            }.collect { (stats, artists, friendsCount) ->
                if (_userProfile.value.isSignedIn) {
                    socialCoordinator.syncPublicProfileStats(
                        stats = stats,
                        friendsCount = friendsCount,
                        followedArtists = artists
                    )
                }
            }
        }

        // Strict Auth Gate & Per-User Session Isolation synchronized with real FirebaseAuth
        viewModelScope.launch {
            authManager.authState.collect { state ->
                when (state) {
                    is AuthState.Authenticated -> {
                        val user = state.user
                        val currentSaved = _userProfile.value
                        val cachedGoogle = authManager.latestGoogleProfile
                        val resolvedAvatar = cachedGoogle?.avatarUri
                            ?: authManager.upgradeGoogleAvatarUrl(user.photoUrl?.toString())
                            ?: currentSaved.avatarUri?.takeIf { currentSaved.id == user.uid }
                        val resolvedEmail = user.email?.takeIf { it.isNotBlank() }
                            ?: cachedGoogle?.email?.takeIf { it.isNotBlank() }
                            ?: "user@google.com"
                        val resolvedName = cachedGoogle?.displayName?.takeIf { it.isNotBlank() }
                            ?: user.displayName?.takeIf { it.isNotBlank() }
                            ?: currentSaved.displayName.takeIf { currentSaved.id == user.uid && it.isNotBlank() }
                            ?: resolvedEmail.substringBefore("@").replaceFirstChar { it.uppercase() }
                        val profile = UserProfile(
                            id = user.uid,
                            displayName = resolvedName,
                            email = resolvedEmail,
                            avatarUri = resolvedAvatar,
                            isSignedIn = true,
                            isGoogleUser = true,
                            hasCompletedOnboarding = true
                        )
                        activateAuthenticatedUserSession(profile)
                    }
                    is AuthState.Unauthenticated -> {
                        socialCoordinator.onUserSignedOut()
                        lastSyncedUserId = null
                        statsService.setActiveUser(null)
                        _userProfile.value = UserProfile(
                            id = "",
                            displayName = "Tunify",
                            email = "",
                            avatarUri = null,
                            isSignedIn = false,
                            isGoogleUser = false,
                            hasCompletedOnboarding = false
                        )
                    }
                    is AuthState.Loading, is AuthState.Error -> {
                        // Keep current state while checking session or displaying auth error
                    }
                }
            }
        }

        // Setup real-time network connectivity monitor
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val activeNetwork = cm.activeNetwork
            val capabilities = cm.getNetworkCapabilities(activeNetwork)
            _isOnline.value = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()

            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _isOnline.value = true
                }

                override fun onLost(network: Network) {
                    _isOnline.value = false
                }
            }
            networkCallback = cb
            cm.registerNetworkCallback(request, cb)
        } catch (_: Exception) {
            _isOnline.value = true
        }
    }

    private var searchJob: kotlinx.coroutines.Job? = null

    // YouTube Search Feature (Filtered for songs & music tracks only)
    fun searchYouTube(
        query: String,
        resultType: MusicResultType = MusicResultType.SONGS,
        debounceMs: Long = 0L
    ) {
        val clean = query.trim()
        searchJob?.cancel()

        if (clean.isBlank()) {
            _isSearchingYt.value = false
            _ytSearchResults.value = emptyList()
            _ytSearchError.value = null
            return
        }

        searchJob = viewModelScope.launch {
            if (debounceMs > 0L) {
                kotlinx.coroutines.delay(debounceMs)
            }
            _isSearchingYt.value = true
            _ytSearchError.value = null

            val result = youTubeSearchEngine.search(clean, resultType)
            _isSearchingYt.value = false
            result.onSuccess { list ->
                _ytSearchResults.value = list
                if (list.isNotEmpty() && debounceMs == 0L) {
                    recordRecentSearch(clean)
                }
                if (list.isEmpty()) {
                    _ytSearchError.value = if (_appLanguage.value == com.example.util.AppLanguage.ENGLISH) {
                        "No matching results for \"$clean\""
                    } else {
                        "لم يتم العثور على نتائج مطابقة لـ \"$clean\""
                    }
                }
            }.onFailure { err ->
                _ytSearchError.value = err.localizedMessage ?: if (_appLanguage.value == com.example.util.AppLanguage.ENGLISH) {
                    "Unable to search right now. Check your internet connection."
                } else {
                    "تعذر البحث، يرجى التأكد من اتصال الإنترنت والمحاولة ثانية"
                }
            }
        }
    }

    private fun recentSearchPrefKey(): String {
        val uid = _userProfile.value.id.takeIf { it.isNotBlank() } ?: "anon"
        return "recent_searches_csv_$uid"
    }

    private fun recordRecentSearch(term: String) {
        val clean = term.trim()
        if (clean.length < 2) return
        val updated = (listOf(clean) + _recentSearches.value.filterNot { it.equals(clean, ignoreCase = true) }).take(6)
        _recentSearches.value = updated
        prefs.edit().putString(recentSearchPrefKey(), updated.joinToString("||")).apply()
    }

    fun clearRecentSearches() {
        _recentSearches.value = emptyList()
        prefs.edit().remove(recentSearchPrefKey()).apply()
    }

    /**
     * Loads Spotify-style playable song suggestions tailored to the user's listening taste
     * (followed artists / library artists, falling back to top Arabic & global tracks).
     */
    fun loadSuggestedOnlineSongs(forceRefresh: Boolean = false) {
        if (!forceRefresh && (_suggestedOnlineSongs.value.isNotEmpty() || _isLoadingSuggestions.value)) {
            return
        }
        // Restore persisted user-scoped recent searches lazily
        if (_recentSearches.value.isEmpty()) {
            val saved = prefs.getString(recentSearchPrefKey(), "") ?: ""
            if (saved.isNotBlank()) {
                _recentSearches.value = saved.split("||").filter { it.isNotBlank() }.take(6)
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            _isLoadingSuggestions.value = true
            try {
                val userArtists = (
                    followedArtists.value.map { it.artistName } +
                        recentlyPlayedSongs.value.map { it.artist } +
                        allSongs.value.map { it.artist }
                    )
                    .map { it.trim() }
                    .filter {
                        it.length >= 2 &&
                            !it.equals("Unknown Artist", true) &&
                            !it.equals("فنان غير معروف", true) &&
                            !it.contains("Topic", true)
                    }
                    .distinct()

                val seedQueries = if (userArtists.size >= 2) {
                    userArtists.shuffled().take(2)
                } else {
                    listOf("Marwan Pablo", "Amr Diab", "Wegz", "The Weeknd", "Cairokee").shuffled().take(2)
                }

                val collected = mutableListOf<YouTubeSearchResult>()
                for (seed in seedQueries) {
                    val res = youTubeSearchEngine.search(seed, MusicResultType.SONGS).getOrDefault(emptyList())
                    collected.addAll(res.take(6))
                }
                _suggestedOnlineSongs.value = collected.distinctBy { it.id }.take(12)
            } catch (e: Exception) {
                Log.w("MusicViewModel", "Error loading suggested songs", e)
            } finally {
                _isLoadingSuggestions.value = false
            }
        }
    }

    fun clearYouTubeSearch() {
        _ytSearchResults.value = emptyList()
        _ytSearchError.value = null
    }

    // Real Firebase Google Sign-In via Jetpack Credential Manager
    fun signInWithGoogle(activityContext: Context, onResult: ((Result<UserProfile>) -> Unit)? = null) {
        viewModelScope.launch {
            val result = authManager.signInWithGoogle(activityContext)
            result.onSuccess { profile ->
                activateAuthenticatedUserSession(profile)
            }
            onResult?.invoke(result)
        }
    }

    fun updateProfile(displayName: String, avatarUri: String?) {
        val current = _userProfile.value
        if (!current.isSignedIn || current.id.isBlank()) return
        val updated = current.copy(
            displayName = displayName.ifBlank { current.displayName },
            avatarUri = avatarUri ?: current.avatarUri
        )
        _userProfile.value = updated
        socialCoordinator.onProfileUpdated(
            profile = updated,
            currentSong = _playerState.value.currentSong,
            isPlaying = _playerState.value.isPlaying
        )
        viewModelScope.launch(Dispatchers.IO) {
            firestoreSync.saveUserProfile(updated)
        }
    }

    /**
     * Strict Sign Out: stops active playback, wipes ALL local/in-memory user library/download/stats state
     * so another account NEVER sees leftover tracks, signs out of Firebase & Credential Manager,
     * and returns immediately to LoginScreen.
     */
    fun signOut() {
        viewModelScope.launch {
            onlineStreamJob?.cancel()
            onlineStreamRequestId.incrementAndGet()
            isResolvingOnlineStream = false
            searchJob?.cancel()
            aiVibeJob?.cancel()
            lyricsFetchJob?.cancel()

            mediaService?.stopPlayback()
            audioPlayerEngine.stop()
            com.example.widget.TunifyMusicWidgetProvider.clearWidget(context)

            _playbackPositionMs.value = 0L
            _playerState.value = PlayerState(
                fxMode = _playerState.value.fxMode,
                reverbIntensity = _playerState.value.reverbIntensity,
                crossfadeSeconds = _playerState.value.crossfadeSeconds
            )
            _lyricsState.value = LyricsState()
            _aiVibeState.value = AiVibeUiState.Idle
            _ytSearchResults.value = emptyList()
            _ytSearchError.value = null
            _suggestedOnlineSongs.value = emptyList()
            _recentSearches.value = emptyList()
            _analyzedMedia.value = null
            _analyzeError.value = null
            _lastDownloadedSong.value = null
            _downloadStatusText.value = ""
            downloadManager.clearAllTasks()

            kotlinx.coroutines.withContext(Dispatchers.IO) {
                repository.clearAllUserLocalData()
                com.example.cache.StreamAudioCacheManager.getInstance(context).clearCache()
            }

            statsService.setActiveUser(null)
            lastSyncedUserId = null

            prefs.edit()
                .remove("active_local_user_id")
                .remove("is_guest_mode")
                .remove("user_id")
                .remove("user_name")
                .remove("user_email")
                .remove("user_avatar")
                .remove("is_signed_in")
                .remove("is_google_user")
                .remove("has_completed_onboarding")
                .apply()

            _userProfile.value = UserProfile(
                id = "",
                displayName = "Tunify",
                email = "",
                avatarUri = null,
                isSignedIn = false,
                isGoogleUser = false,
                hasCompletedOnboarding = false
            )
            socialCoordinator.onUserSignedOut()
            authManager.signOut()
            refreshStorageStats()
        }
    }

    fun clearAuthError() {
        authManager.clearError()
    }

    private fun activateAuthenticatedUserSession(profile: UserProfile) {
        if (!profile.isSignedIn || profile.id.isBlank()) return
        _userProfile.value = profile

        val alreadyActive = lastSyncedUserId == profile.id
        if (alreadyActive) return
        lastSyncedUserId = profile.id

        socialCoordinator.onUserSignedIn(
            profile = profile,
            currentSong = _playerState.value.currentSong,
            isPlaying = _playerState.value.isPlaying
        )
        socialCoordinator.checkForUpdates(manualCheck = false)

        viewModelScope.launch(Dispatchers.IO) {
            val previousLocalUid = prefs.getString("active_local_user_id", null)
            // Strict per-user isolation: if local DB belonged to another user (or pre-auth legacy state), wipe first!
            if (previousLocalUid != profile.id) {
                repository.clearAllUserLocalData()
                downloadManager.clearAllTasks()
                com.example.cache.StreamAudioCacheManager.getInstance(context).clearCache()
                prefs.edit().putString("active_local_user_id", profile.id).apply()
            }

            // Scope stats & recent searches strictly to this authenticated user
            statsService.setActiveUser(profile.id)
            val savedRecent = prefs.getString("recent_searches_csv_${profile.id}", "") ?: ""
            _recentSearches.value = savedRecent.split("||").filter { it.isNotBlank() }.take(6)

            // Persist user profile & sync ONLY playlists/favorites onto existing on-device songs (ZERO ghost tracks!)
            firestoreSync.saveUserProfile(profile)
            // Enforce strict On-Device Library Rule immediately after login
            verifyOnDeviceLibraryIntegrity()
            firestoreSync.restoreUserDataFromCloud(profile.id, repository)
            verifyOnDeviceLibraryIntegrity()

            // Clean stale legacy albumart URIs on this user's on-device songs without modifying original titles
            val userSongs = repository.getAllSongsOnce()
            for (song in userSongs) {
                val cleanCover = if (song.coverUri?.contains("media/external/audio/albumart", true) == true) null else song.coverUri
                if (cleanCover != song.coverUri) {
                    repository.updateSong(
                        song.copy(
                            coverUri = cleanCover,
                            artworkUrl = cleanCover
                        )
                    )
                }
            }
            repository.normalizeAndDeduplicateFollowedArtists()
            statsService.migrateAndNormalizeStats(repository.getAllSongsOnce())
            refreshStorageStats()
        }
    }

    /**
     * FIX 2: Strict On-Device Integrity Verification.
     * Audits every track in Room and automatically purges any old cloud/ghost/missing track
     * that does NOT have a real, readable, non-empty audio file physically present on this device.
     */
    private suspend fun verifyOnDeviceLibraryIntegrity(): Int {
        val cacheManager = com.example.cache.StreamAudioCacheManager.getInstance(context)
        val allLocalRows = repository.getAllSongsOnce()
        var purgedCount = 0
        for (song in allLocalRows) {
            val playableOnDevice = com.example.util.PublicMusicStorageHelper.isAudioUriPlayableOnDevice(
                context = context,
                uriOrPath = song.localUri,
                cacheManager = cacheManager
            )
            if (!playableOnDevice) {
                repository.deleteCorruptSongWithoutBlocking(song.id)
                downloadManager.removeTaskForSong(song)
                purgedCount++
            } else if (!song.isDownloaded) {
                // Real verified on-device file should always carry isDownloaded = true
                repository.updateSong(song.copy(isDownloaded = true))
            }
        }
        return purgedCount
    }

    /**
     * One-tap Settings action: permanently deletes all leftover old/ghost cloud track rows
     * tied to the signed-in user in Firestore and purges any non-device ghost rows locally.
     */
    fun clearOldCloudLibrary(onCompleted: ((Int) -> Unit)? = null) {
        if (_isClearingCloudLibrary.value) return
        val userId = _userProfile.value.id
        if (!_userProfile.value.isSignedIn || userId.isBlank()) {
            onCompleted?.invoke(0)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _isClearingCloudLibrary.value = true
            var totalRemoved = 0
            try {
                val localPurged = verifyOnDeviceLibraryIntegrity()
                val verifiedDeviceSongs = repository.getAllSongsOnce()
                val cloudDeleted = firestoreSync.clearOldCloudLibrary(userId, verifiedDeviceSongs).getOrDefault(0)
                totalRemoved = cloudDeleted + localPurged
                refreshStorageStats()
            } catch (e: Exception) {
                Log.w("MusicViewModel", "Error clearing old cloud library", e)
            } finally {
                _isClearingCloudLibrary.value = false
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    onCompleted?.invoke(totalRemoved)
                }
            }
        }
    }

    /**
     * Critical Playback Handler:
     * Plays the EXACT selected song. Prevents two songs from playing together.
     */
    fun playSong(song: Song, newQueue: List<Song>? = null) {
        _playerState.update { it.copy(errorMessage = null) }

        val queueToUse = if (!newQueue.isNullOrEmpty()) newQueue else {
            if (_playerState.value.queue.any { it.id == song.id }) {
                _playerState.value.queue
            } else {
                listOf(song)
            }
        }
        val targetIndex = queueToUse.indexOfFirst { it.id == song.id }.let { if (it >= 0) it else 0 }

        val cacheManager = com.example.cache.StreamAudioCacheManager.getInstance(context)

        // Check if an offline/downloaded copy already exists in the user's library for instant zero-buffering playback
        val localMatchInLibrary = if (song.localUri.startsWith("http://", true) || song.localUri.startsWith("https://", true) || song.localUri.isBlank()) {
            allSongs.value.firstOrNull { lib ->
                val libLocalOk = isLocalAudioAccessible(lib.localUri, cacheManager)
                if (!libLocalOk) false
                else {
                    val sameSource = !song.sourceUrl.isNullOrBlank() && song.sourceUrl == lib.sourceUrl
                    val sameMeta = AudioDownloadManager.isSameTitle(lib.title, song.title) &&
                        com.example.util.ArtistNormalizer.isSameArtist(lib.artist, song.artist)
                    sameSource || sameMeta
                }
            }
        } else null

        val effectiveSong = localMatchInLibrary ?: song
        val isLocalFile = isLocalAudioAccessible(effectiveSong.localUri, cacheManager)

        // FIX 1: If a song was marked as downloaded, but its local file is missing or corrupted on disk,
        // automatically clear its broken "downloaded" flag and notify cleanly instead of playing silence!
        if (effectiveSong.isDownloaded && !isLocalFile) {
            val repairedSong = effectiveSong.copy(
                isDownloaded = false,
                localUri = effectiveSong.sourceUrl.orEmpty(),
                localFilePath = null,
                fileSize = 0L
            )
            if (effectiveSong.id > 0L) {
                viewModelScope.launch(Dispatchers.IO) {
                    repository.updateSong(repairedSong)
                    downloadManager.removeTaskForSong(effectiveSong)
                    refreshStorageStats()
                }
            }
            val hasOnlineFallback = !effectiveSong.sourceUrl.isNullOrBlank() &&
                (effectiveSong.sourceUrl.startsWith("http://", true) || effectiveSong.sourceUrl.startsWith("https://", true))
            if (!hasOnlineFallback) {
                _playerState.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        errorMessage = if (_appLanguage.value == com.example.util.AppLanguage.ENGLISH) {
                            "Offline audio file is missing or corrupted. Download badge cleared — please re-download."
                        } else {
                            "ملف الصوت المحمل تالف أو غير موجود. تم إلغاء علامة التحميل — يرجى إعادة التحميل."
                        }
                    )
                }
                return
            }
        }

        val isCached = cacheManager.isSongAvailableOffline(effectiveSong)
        val candidateOnlineUrl = when {
            effectiveSong.localUri.startsWith("http://", true) || effectiveSong.localUri.startsWith("https://", true) -> effectiveSong.localUri
            !effectiveSong.sourceUrl.isNullOrBlank() && (effectiveSong.sourceUrl.startsWith("http://", true) || effectiveSong.sourceUrl.startsWith("https://", true)) -> effectiveSong.sourceUrl
            else -> ""
        }
        val needsOnlineResolution = !isLocalFile && !isCached && candidateOnlineUrl.isNotBlank()

        if (needsOnlineResolution) {
            onlineStreamJob?.cancel()
            val reqId = onlineStreamRequestId.incrementAndGet()
            isResolvingOnlineStream = true

            // Stop/pause the previously playing track immediately so audio never keeps playing
            // silently in the background while loading the newly selected online track.
            mediaService?.pause()
            audioPlayerEngine.pause()

            val initialStatus = if (_appLanguage.value == com.example.util.AppLanguage.ENGLISH) {
                "Loading original track..."
            } else {
                "جارِ تجهيز الأغنية الأصلية..."
            }

            _playbackPositionMs.value = 0L
            _playerState.update {
                it.copy(
                    currentSong = song,
                    queue = queueToUse,
                    currentQueueIndex = targetIndex,
                    currentPositionMs = 0L,
                    durationMs = song.durationMs,
                    isPlaying = false,
                    isBuffering = true,
                    streamPreparationProgress = 0.08f,
                    streamPreparationStatus = initialStatus,
                    errorMessage = null
                )
            }

            // Load lyrics immediately while stream is preparing
            loadLyricsForSong(song)

            onlineStreamJob = viewModelScope.launch(Dispatchers.IO) {
                try {
                    val directStreamUrl = com.example.download.OnlineStreamResolver.resolveStreamUrl(
                        youtubeUrl = candidateOnlineUrl,
                        title = song.title,
                        artist = song.artist,
                        context = context,
                        onProgress = { progress, status ->
                            if (reqId == onlineStreamRequestId.get()) {
                                _playerState.update {
                                    it.copy(
                                        isBuffering = true,
                                        streamPreparationProgress = progress,
                                        streamPreparationStatus = status
                                    )
                                }
                            }
                        },
                        expectedDurationMs = song.durationMs
                    )
                    if (reqId != onlineStreamRequestId.get()) return@launch
                    if (!directStreamUrl.isNullOrBlank()) {
                        val resolvedSong = song.copy(localUri = directStreamUrl)
                        kotlinx.coroutines.withContext(Dispatchers.Main) {
                            if (reqId != onlineStreamRequestId.get()) return@withContext
                            isResolvingOnlineStream = false
                            _playerState.update {
                                it.copy(
                                    streamPreparationProgress = null,
                                    streamPreparationStatus = null
                                )
                            }
                            playDirectSong(resolvedSong, queueToUse)
                        }
                    } else {
                        kotlinx.coroutines.withContext(Dispatchers.Main) {
                            if (reqId != onlineStreamRequestId.get()) return@withContext
                            isResolvingOnlineStream = false
                            _playerState.update {
                                it.copy(
                                    isBuffering = false,
                                    streamPreparationProgress = null,
                                    streamPreparationStatus = null,
                                    errorMessage = if (_appLanguage.value == com.example.util.AppLanguage.ENGLISH) {
                                        "Could not load the original audio stream. Please try again."
                                    } else {
                                        "تعذر تشغيل البث المباشر. يرجى التحقق من اتصال الإنترنت والمحاولة مرة أخرى."
                                    }
                                )
                            }
                        }
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Log.e("MusicViewModel", "Online stream error in playSong", e)
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        if (reqId != onlineStreamRequestId.get()) return@withContext
                        isResolvingOnlineStream = false
                        _playerState.update {
                            it.copy(
                                isBuffering = false,
                                streamPreparationProgress = null,
                                streamPreparationStatus = null,
                                errorMessage = if (_appLanguage.value == com.example.util.AppLanguage.ENGLISH) {
                                    "Stream error: ${e.localizedMessage}"
                                } else {
                                    "تعذر تشغيل البث: ${e.localizedMessage}"
                                }
                            )
                        }
                    }
                }
            }
            return
        }

        // Cancel any in-flight online stream request when switching to a local/cached track
        onlineStreamJob?.cancel()
        onlineStreamRequestId.incrementAndGet()
        isResolvingOnlineStream = false

        // If already cached offline for an online track, serve the validated cached path directly with ZERO buffering
        val songToPlay = if (!isLocalFile && isCached) {
            val cachedPath = cacheManager.resolvePlayableUri(effectiveSong)
            if (cachedPath.isNotBlank()) effectiveSong.copy(localUri = cachedPath) else effectiveSong
        } else {
            effectiveSong
        }

        playDirectSong(songToPlay, queueToUse)
    }

    private fun playDirectSong(song: Song, queueToUse: List<Song>) {
        val targetIndex = queueToUse.indexOfFirst { it.id == song.id }.let { if (it >= 0) it else 0 }
        _playbackPositionMs.value = 0L
        _playerState.update {
            it.copy(
                currentSong = song,
                queue = queueToUse,
                currentQueueIndex = targetIndex,
                currentPositionMs = 0L,
                durationMs = song.durationMs
            )
        }

        // Fetch synchronized lyrics & artist spotlight automatically for the newly playing song
        loadLyricsForSong(song)
        refreshArtistSpotlightFor(song.artist)

        val svc = mediaService
        if (svc != null) {
            // Strict single-active-audio mutex: never allow fallback engine to overlap MediaPlaybackService
            audioPlayerEngine.stop()
            svc.playSong(song, queueToUse)
            viewModelScope.launch(Dispatchers.IO) {
                val userId = _userProfile.value.id
                firestoreSync.recordPlaybackStats(userId, song.id, song.title)
            }
        } else {
            // Play via fallback engine with synchronized single-player isolation
            audioPlayerEngine.play(song)
            viewModelScope.launch(Dispatchers.IO) {
                repository.recordPlayback(song.id)
                val userId = _userProfile.value.id
                firestoreSync.recordPlaybackStats(userId, song.id, song.title)
                refreshStorageStats()
            }
        }
    }

    // ==================== ONE-CLICK AUDIO FX, SLEEP TIMER & ARTIST SPOTLIGHT ====================

    fun setAudioFxMode(mode: com.example.model.AudioFxMode) {
        val st = _playerState.value
        _playerState.update { it.copy(fxMode = mode, errorMessage = null) }
        mediaService?.setAudioFxMode(mode)
        audioPlayerEngine.setAudioFx(mode, st.reverbIntensity, st.bassClarityBoost)
    }

    fun setReverbIntensity(intensity: Float) {
        val clamped = intensity.coerceIn(0f, 1f)
        val st = _playerState.value
        _playerState.update { it.copy(reverbIntensity = clamped) }
        mediaService?.setReverbIntensity(clamped)
        audioPlayerEngine.setAudioFx(st.fxMode, clamped, st.bassClarityBoost)
    }

    fun setBassClarityBoost(enabled: Boolean) {
        val st = _playerState.value
        _playerState.update { it.copy(bassClarityBoost = enabled) }
        mediaService?.setBassClarityBoost(enabled)
        audioPlayerEngine.setAudioFx(st.fxMode, st.reverbIntensity, enabled)
    }

    fun setCrossfadeSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(0, 8)
        _playerState.update { it.copy(crossfadeSeconds = clamped) }
        mediaService?.setCrossfadeSeconds(clamped)
    }

    fun cycleAudioFxMode() {
        val next = when (_playerState.value.fxMode) {
            com.example.model.AudioFxMode.NORMAL -> com.example.model.AudioFxMode.SLOWED_REVERB
            com.example.model.AudioFxMode.SLOWED_REVERB -> com.example.model.AudioFxMode.NIGHTCORE
            com.example.model.AudioFxMode.NIGHTCORE -> com.example.model.AudioFxMode.NORMAL
        }
        setAudioFxMode(next)
    }

    fun setSleepTimerMinutes(minutes: Int) {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        _sleepTimerEndOfTrack.value = false
        mediaService?.setStopAfterCurrentTrack(false)
        if (minutes <= 0) {
            _sleepTimerRemainingMs.value = null
            return
        }
        val totalMs = minutes * 60_000L
        _sleepTimerRemainingMs.value = totalMs
        sleepTimerJob = viewModelScope.launch {
            var remaining = totalMs
            while (remaining > 0L) {
                kotlinx.coroutines.delay(1000L)
                remaining = (remaining - 1000L).coerceAtLeast(0L)
                _sleepTimerRemainingMs.value = remaining
            }
            mediaService?.pause()
            audioPlayerEngine.pause()
            _sleepTimerRemainingMs.value = null
        }
    }

    fun setSleepTimerEndOfTrack() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        _sleepTimerRemainingMs.value = null
        _sleepTimerEndOfTrack.value = true
        mediaService?.setStopAfterCurrentTrack(true)
    }

    private fun refreshArtistSpotlightFor(rawArtist: String) {
        val normalizedKey = com.example.util.ArtistNormalizer.normalizeKey(rawArtist)
        if (normalizedKey.isBlank() || com.example.util.ArtistNormalizer.isUnknownArtist(rawArtist)) {
            lastSpotlightArtistKey = null
            _currentArtistSpotlight.value = null
            return
        }
        if (normalizedKey == lastSpotlightArtistKey && _currentArtistSpotlight.value != null) {
            return
        }
        lastSpotlightArtistKey = normalizedKey
        _currentArtistSpotlight.value = null
        artistSpotlightJob?.cancel()
        artistSpotlightJob = viewModelScope.launch(Dispatchers.IO) {
            val info = runCatching { youTubeSearchEngine.fetchArtistSpotlight(rawArtist) }.getOrNull()
            if (lastSpotlightArtistKey == normalizedKey) {
                _currentArtistSpotlight.value = info
            }
        }
    }

    // ==================== SPOTIFY-STYLE FULL ARTIST PROFILE ====================

    fun openArtistProfile(artistName: String, initialAvatarUrl: String = "") {
        val cleanName = artistName.trim()
        if (cleanName.isBlank() || com.example.util.ArtistNormalizer.isUnknownArtist(cleanName)) return
        val normalizedKey = com.example.util.ArtistNormalizer.canonicalArtistId(cleanName)

        val localFollowed = followedArtists.value.firstOrNull {
            com.example.util.ArtistNormalizer.isSameArtist(it.artistName, cleanName)
        }
        val localSongs = allSongs.value.filter {
            com.example.util.ArtistNormalizer.isSameArtist(it.artist, cleanName)
        }
        val resolvedInitialAvatar = initialAvatarUrl.takeIf { it.isNotBlank() }
            ?: localFollowed?.avatarUrl?.takeIf { it.isNotBlank() }
            ?: com.example.util.ArtistImageResolver.getInitialArtistPhoto(cleanName)

        _artistProfileState.value = ArtistProfileUiState(
            artistName = cleanName,
            avatarUrl = resolvedInitialAvatar,
            isVerified = true,
            isLoading = true,
            localSongs = localSongs
        )

        artistProfileJob?.cancel()
        artistProfileJob = viewModelScope.launch(Dispatchers.IO) {
            val profileData = runCatching { youTubeSearchEngine.fetchArtistProfile(cleanName) }
                .getOrNull()
            val resolvedPhoto = profileData?.spotlight?.avatarUrl?.takeIf { it.isNotBlank() }
                ?: com.example.util.ArtistImageResolver.resolveRealArtistPhoto(
                    context = context,
                    artistName = cleanName,
                    fallbackUrl = resolvedInitialAvatar
                )

            if (resolvedPhoto.isNotBlank()) {
                updateArtistPhoto(cleanName, resolvedPhoto)
            }

            _artistProfileState.update { current ->
                if (current == null ||
                    com.example.util.ArtistNormalizer.canonicalArtistId(current.artistName) != normalizedKey
                ) {
                    current
                } else {
                    current.copy(
                        artistName = profileData?.artistName?.ifBlank { current.artistName } ?: current.artistName,
                        avatarUrl = resolvedPhoto.ifBlank { current.avatarUrl },
                        isVerified = profileData?.spotlight?.isVerified ?: current.isVerified,
                        subscriberCountText = profileData?.spotlight?.subscriberCountText,
                        bioSnippet = profileData?.spotlight?.descriptionSnippet,
                        popularTracks = profileData?.popularTracks.orEmpty(),
                        latestReleases = profileData?.latestReleases.orEmpty(),
                        latestSingle = profileData?.latestSingle,
                        isLoading = false
                    )
                }
            }
        }
    }

    fun closeArtistProfile() {
        artistProfileJob?.cancel()
        artistProfileJob = null
        _artistProfileState.value = null
    }

    fun playArtistQueue(
        tracks: List<YouTubeSearchResult>,
        localSongs: List<Song>,
        artistName: String,
        startIndex: Int = 0,
        shuffle: Boolean = false
    ) {
        if (tracks.isNotEmpty()) {
            val baseQueue = tracks.mapIndexed { idx, res ->
                val durMs = parseDurationStringToMs(res.duration)
                val stableId = -kotlin.math.abs((res.url.hashCode() * 31) + idx).toLong().coerceAtLeast(1L)
                Song(
                    id = stableId,
                    localUri = res.url,
                    title = res.title.trim().ifBlank { "Tunify Track" },
                    artist = res.artist.trim().ifBlank { artistName },
                    album = artistName,
                    durationMs = durMs,
                    coverUri = res.thumbnailUrl,
                    artworkUrl = res.thumbnailUrl,
                    isDownloaded = false,
                    sourceUrl = res.url,
                    isFavorite = false,
                    addedDate = System.currentTimeMillis()
                )
            }
            val finalQueue = if (shuffle) {
                val chosen = baseQueue.getOrNull(startIndex)
                val rest = baseQueue.filterIndexed { i, _ -> i != startIndex }.shuffled()
                if (chosen != null) listOf(chosen) + rest else baseQueue.shuffled()
            } else {
                baseQueue
            }
            val targetSong = if (shuffle) finalQueue.first() else finalQueue.getOrElse(startIndex) { finalQueue.first() }
            if (shuffle && !_playerState.value.isShuffle) {
                toggleShuffle()
            }
            playSong(targetSong, finalQueue)
            return
        }

        if (localSongs.isNotEmpty()) {
            val finalQueue = if (shuffle) localSongs.shuffled() else localSongs
            val targetSong = if (shuffle) finalQueue.first() else finalQueue.getOrElse(startIndex) { finalQueue.first() }
            if (shuffle && !_playerState.value.isShuffle) {
                toggleShuffle()
            }
            playSong(targetSong, finalQueue)
        }
    }

    fun createPlaylistSongPlaceholder(track: YouTubeSearchResult, artistFallback: String): Song {
        val existing = allSongs.value.firstOrNull {
            (!it.sourceUrl.isNullOrBlank() && it.sourceUrl == track.url) ||
                (AudioDownloadManager.isSameTitle(it.title, track.title) &&
                    com.example.util.ArtistNormalizer.isSameArtist(it.artist, track.artist.ifBlank { artistFallback }))
        }
        if (existing != null) return existing
        return Song(
            id = 0L,
            localUri = track.url,
            title = track.title.trim().ifBlank { "Tunify Track" },
            artist = track.artist.trim().ifBlank { artistFallback },
            album = artistFallback,
            durationMs = parseDurationStringToMs(track.duration),
            coverUri = track.thumbnailUrl,
            artworkUrl = track.thumbnailUrl,
            isDownloaded = false,
            sourceUrl = track.url,
            addedDate = System.currentTimeMillis()
        )
    }

    fun addTrackToPlaylist(playlistId: Long, track: YouTubeSearchResult, artistFallback: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val song = findOrInsertSongForTrack(track, artistFallback)
            repository.addSongToPlaylist(playlistId, song.id)
        }
    }

    fun toggleFavoriteForSearchResult(track: YouTubeSearchResult, artistFallback: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val song = findOrInsertSongForTrack(track, artistFallback)
            repository.toggleFavorite(song.id, song.isFavorite)
        }
    }

    private suspend fun findOrInsertSongForTrack(track: YouTubeSearchResult, artistFallback: String): Song {
        val byUrl = repository.findExistingSong(sourceUrl = track.url)
        if (byUrl != null) return byUrl
        val cleanArtist = track.artist.trim().ifBlank { artistFallback }
        val byMeta = repository.findExistingSong(title = track.title.trim(), artist = cleanArtist)
        if (byMeta != null) return byMeta
        val draft = Song(
            localUri = track.url,
            title = track.title.trim().ifBlank { "Tunify Track" },
            artist = cleanArtist,
            album = artistFallback,
            durationMs = parseDurationStringToMs(track.duration),
            coverUri = track.thumbnailUrl,
            artworkUrl = track.thumbnailUrl,
            isDownloaded = false,
            sourceUrl = track.url,
            addedDate = System.currentTimeMillis()
        )
        val insertedId = repository.insertSong(draft)
        return draft.copy(id = insertedId)
    }

    // ==================== AI VIBE SEARCH & LYRIC CARD AI SUGGEST ====================

    fun setVibeSourceMode(mode: com.example.service.VibeSourceMode) {
        _vibeSourceMode.value = mode
    }

    fun runAiVibeSearch(
        vibeQuery: String,
        sourceMode: com.example.service.VibeSourceMode = _vibeSourceMode.value
    ) {
        val clean = vibeQuery.trim()
        if (clean.isBlank()) return
        _vibeSourceMode.value = sourceMode
        aiVibeJob?.cancel()
        _aiVibeState.value = AiVibeUiState.Loading

        aiVibeJob = viewModelScope.launch {
            try {
                val lang = _appLanguage.value
                val result = when (sourceMode) {
                    com.example.service.VibeSourceMode.YOUTUBE_DISCOVERY -> {
                        aiVibeService.discoverYouTubeVibe(clean, lang)
                    }
                    com.example.service.VibeSourceMode.MY_LIBRARY -> {
                        aiVibeService.matchLibraryVibe(clean, allSongs.value, lang)
                    }
                }
                _aiVibeState.value = AiVibeUiState.Success(result)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                _aiVibeState.value = AiVibeUiState.Error(
                    e.localizedMessage ?: if (_appLanguage.value == com.example.util.AppLanguage.ARABIC) {
                        "تعذر إنشاء قائمة المزاج حالياً. يرجى المحاولة مرة أخرى."
                    } else {
                        "Could not generate vibe playlist right now. Please try again."
                    }
                )
            }
        }
    }

    fun clearAiVibeSearch() {
        aiVibeJob?.cancel()
        _aiVibeState.value = AiVibeUiState.Idle
    }

    fun playAllVibeYouTubeTracks(tracks: List<YouTubeSearchResult>) {
        if (tracks.isEmpty()) return
        val queueSongs = tracks.mapIndexed { idx, r ->
            Song(
                id = System.currentTimeMillis() + idx,
                localUri = r.url,
                title = r.title.trim(),
                artist = r.artist.trim().ifBlank { "YouTube" },
                album = "Tunify Vibe",
                durationMs = parseDurationStringToMs(r.duration),
                coverUri = r.thumbnailUrl,
                artworkUrl = r.thumbnailUrl,
                isDownloaded = false,
                sourceUrl = r.url
            )
        }
        playSong(queueSongs.first(), queueSongs)
    }

    suspend fun suggestLyricCardLines(song: Song): Result<List<String>> {
        return try {
            val norm = com.example.util.ArtistNormalizer.normalizeTrack(song.title, song.artist)
            val lines = aiVibeService.suggestIconicLyricLines(norm.cleanTitle, norm.displayArtist, _appLanguage.value)
            Result.success(lines)
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseDurationStringToMs(raw: String): Long {
        return try {
            val parts = raw.split(":").mapNotNull { it.trim().toLongOrNull() }
            when (parts.size) {
                3 -> (parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000L
                2 -> (parts[0] * 60 + parts[1]) * 1000L
                1 -> parts[0] * 1000L
                else -> 180_000L
            }
        } catch (_: Exception) {
            180_000L
        }
    }

    fun togglePlayPause() {
        if (isResolvingOnlineStream) return
        val svc = mediaService
        if (svc != null) {
            svc.togglePlayPause()
            return
        }

        val current = _playerState.value
        if (current.currentSong == null) {
            val first = allSongs.value.firstOrNull()
            if (first != null) {
                playSong(first, allSongs.value)
            }
            return
        }

        if (current.isPlaying) {
            audioPlayerEngine.pause()
        } else {
            // If the song was finished or stopped at the end, replay it cleanly from start
            if (_playbackPositionMs.value >= current.durationMs && current.durationMs > 0L) {
                playSong(current.currentSong, current.queue)
            } else {
                audioPlayerEngine.resume()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val svc = mediaService
        if (svc != null) {
            svc.seekTo(positionMs)
        } else {
            audioPlayerEngine.seekTo(positionMs)
            _playbackPositionMs.value = positionMs
        }
    }

    fun next() {
        val svc = mediaService
        if (svc != null) {
            svc.next()
            return
        }

        val state = _playerState.value
        val queue = state.queue
        if (queue.isEmpty()) return

        if (state.repeatMode == RepeatMode.ONE && state.currentSong != null) {
            playSong(state.currentSong, queue)
            return
        }

        val nextIndex = if (state.isShuffle) {
            val remaining = queue.indices.filter { it != state.currentQueueIndex }
            if (remaining.isNotEmpty()) remaining.random() else 0
        } else {
            state.currentQueueIndex + 1
        }

        if (nextIndex in queue.indices) {
            val nextSong = queue[nextIndex]
            playSong(nextSong, queue)
        } else if (state.repeatMode == RepeatMode.ALL && queue.isNotEmpty()) {
            playSong(queue.first(), queue)
        } else {
            audioPlayerEngine.stop()
            _playbackPositionMs.value = 0L
            _playerState.update { it.copy(isPlaying = false, currentPositionMs = 0L) }
        }
    }

    fun previous() {
        val svc = mediaService
        if (svc != null) {
            svc.previous()
            return
        }

        val state = _playerState.value
        val queue = state.queue
        if (queue.isEmpty()) return

        if (_playbackPositionMs.value > 3000L) {
            seekTo(0L)
            return
        }

        val prevIndex = state.currentQueueIndex - 1
        if (prevIndex in queue.indices) {
            playSong(queue[prevIndex], queue)
        } else if (state.repeatMode == RepeatMode.ALL && queue.isNotEmpty()) {
            playSong(queue.last(), queue)
        } else {
            seekTo(0L)
        }
    }

    fun toggleShuffle() {
        val svc = mediaService
        if (svc != null) {
            svc.toggleShuffle()
        } else {
            _playerState.update { it.copy(isShuffle = !it.isShuffle) }
        }
    }

    fun toggleRepeat() {
        val svc = mediaService
        if (svc != null) {
            svc.toggleRepeat()
        } else {
            _playerState.update {
                val nextMode = when (it.repeatMode) {
                    RepeatMode.OFF -> RepeatMode.ALL
                    RepeatMode.ALL -> RepeatMode.ONE
                    RepeatMode.ONE -> RepeatMode.OFF
                }
                it.copy(repeatMode = nextMode)
            }
        }
    }

    private fun handleSongCompletion() {
        if (_sleepTimerEndOfTrack.value) {
            _sleepTimerEndOfTrack.value = false
            _sleepTimerRemainingMs.value = null
            audioPlayerEngine.pause()
            _playerState.update { it.copy(isPlaying = false, currentPositionMs = 0L) }
            return
        }
        val svc = mediaService
        if (svc != null) {
            svc.next()
        } else {
            val state = _playerState.value
            when (state.repeatMode) {
                RepeatMode.ONE -> {
                    state.currentSong?.let { playSong(it, state.queue) }
                }
                RepeatMode.ALL, RepeatMode.OFF -> {
                    next()
                }
            }
        }
    }

    fun toggleFollowArtist(artistName: String, avatarUrl: String = "", genre: String = "") {
        if (artistName.isBlank() || com.example.util.ArtistNormalizer.isUnknownArtist(artistName)) return
        viewModelScope.launch(Dispatchers.IO) {
            val cleanPassed = com.example.util.ArtistImageResolver.normalizeAvatarUrl(avatarUrl)
            val resolvedAvatar = if (cleanPassed.isNotBlank() &&
                com.example.util.ArtistImageResolver.isYouTubeAvatarUrl(cleanPassed)
            ) {
                cleanPassed
            } else {
                val ytResolved = com.example.util.ArtistImageResolver.resolveRealArtistPhoto(context, artistName, cleanPassed)
                ytResolved.ifBlank { cleanPassed }
            }
            val userId = _userProfile.value.id
            val isFollowed = repository.toggleFollowArtist(
                artistName = artistName,
                avatarUrl = resolvedAvatar,
                genre = genre,
                userId = userId
            )
            firestoreSync.syncFollowedArtist(
                userId = userId,
                artistName = artistName,
                isFollowed = isFollowed,
                avatarUrl = resolvedAvatar,
                genre = genre
            )
        }
    }

    fun updateArtistPhoto(artistName: String, photoUrl: String) {
        if (artistName.isBlank() || photoUrl.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val normalized = com.example.util.ArtistImageResolver.normalizeAvatarUrl(photoUrl)
            if (normalized.isNotBlank()) {
                repository.updateFollowedArtistAvatar(artistName, normalized)
                firestoreSync.updateFollowedArtistAvatar(_userProfile.value.id, artistName, normalized)
            }
        }
    }

    suspend fun resolveArtistPhoto(artistName: String, fallbackUrl: String? = null): String {
        return com.example.util.ArtistImageResolver.resolveRealArtistPhoto(context, artistName, fallbackUrl)
    }

    fun isArtistFollowed(artistName: String) = repository.isArtistFollowed(artistName)

    fun toggleFavorite(song: Song) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.toggleFavorite(song.id, song.isFavorite)
            val newFavStatus = !song.isFavorite
            if (_playerState.value.currentSong?.id == song.id) {
                _playerState.update { current ->
                    current.copy(currentSong = current.currentSong?.copy(isFavorite = newFavStatus))
                }
            }
            val userId = _userProfile.value.id
            firestoreSync.syncFavoriteSong(userId, song, newFavStatus)
        }
    }

    /**
     * Loads lyrics (synced or plain) for a song from the open lyrics service.
     * Prevents race conditions with atomic request ID and immediate state reset.
     */
    fun loadLyricsForSong(song: Song, force: Boolean = false) {
        val existing = _lyricsState.value
        if (!force &&
            existing.songId == song.id &&
            existing.errorMessage == null &&
            (existing.isLoading || existing.lines.isNotEmpty() || existing.plainLyrics.isNotBlank())
        ) {
            return
        }
        lyricsFetchJob?.cancel()
        val reqId = lyricsRequestId.incrementAndGet()
        _lyricsState.value = LyricsState(
            songId = song.id,
            songTitle = song.title,
            artist = song.artist,
            album = song.album,
            isLoading = true,
            isSynced = false,
            lines = emptyList(),
            plainLyrics = "",
            errorMessage = null
        )

        lyricsFetchJob = viewModelScope.launch {
            val result = lyricsService.getLyrics(
                songId = song.id,
                title = song.title,
                artist = song.artist,
                album = song.album,
                durationMs = song.durationMs,
                localUri = song.localUri
            )
            // Ensure this result belongs to the latest request and current song
            if (reqId == lyricsRequestId.get() && _playerState.value.currentSong?.id == song.id) {
                _lyricsState.value = result
            }
        }
    }

    /**
     * Search artist top tracks for Follows & Artist Profile screen
     */
    suspend fun searchArtistSongs(artistName: String): List<YouTubeSearchResult> {
        val cleanArtist = artistName.trim()
        if (cleanArtist.isBlank()) return emptyList()
        val query = "$cleanArtist أشهر الأغاني"
        val result = youTubeSearchEngine.search(query, com.example.model.MusicResultType.SONGS)
        return result.getOrDefault(emptyList())
    }

    /**
     * Directly stream/play an online YouTube Search Result instantly without forced downloading.
     * Resolves the actual playable stream URL for the exact matching video.
     */
    fun playYouTubeSearchResult(result: YouTubeSearchResult) {
        val durationMs = parseDurationStringToMs(result.duration)
        val rawTitle = result.title.trim()
        val rawArtist = result.artist.trim().ifBlank { "YouTube" }
        val norm = com.example.util.ArtistNormalizer.normalizeTrack(rawTitle, rawArtist)

        // TRUE INSTANT OFFLINE PLAYBACK: Check if already downloaded locally in library FIRST!
        val downloadedLocal = allSongs.value.firstOrNull { song ->
            val localExists = song.localUri.isNotBlank() &&
                !song.localUri.startsWith("http", true) &&
                (song.localUri.startsWith("content://") || File(song.localUri.removePrefix("file://")).exists())
            if (!localExists) false
            else {
                val songYtId = AudioDownloadManager.extractYouTubeId(song.sourceUrl)
                val itemYtId = AudioDownloadManager.extractYouTubeId(result.url)
                (itemYtId != null && songYtId == itemYtId) ||
                    ((AudioDownloadManager.isSameTitle(song.title, rawTitle) ||
                        AudioDownloadManager.isSameTitle(song.title, norm.cleanTitle)) &&
                        com.example.util.ArtistNormalizer.isSameArtist(song.artist, norm.displayArtist))
            }
        }
        if (downloadedLocal != null) {
            onlineStreamJob?.cancel()
            onlineStreamRequestId.incrementAndGet()
            isResolvingOnlineStream = false
            playDirectSong(downloadedLocal, listOf(downloadedLocal))
            return
        }

        val placeholderSong = Song(
            id = System.currentTimeMillis(),
            localUri = result.url,
            title = rawTitle,
            artist = rawArtist,
            album = "Tunify",
            durationMs = durationMs,
            coverUri = result.thumbnailUrl,
            artworkUrl = result.thumbnailUrl,
            isDownloaded = false,
            sourceUrl = result.url,
            isFavorite = false,
            playCount = 0,
            lastPlayedTimestamp = System.currentTimeMillis(),
            addedDate = System.currentTimeMillis(),
            fileSize = 0L
        )

        // Check offline stream cache before showing ANY buffering state!
        val cacheManager = com.example.cache.StreamAudioCacheManager.getInstance(context)
        if (cacheManager.isSongAvailableOffline(placeholderSong)) {
            val cachedUri = cacheManager.resolvePlayableUri(placeholderSong)
            if (cachedUri.isNotBlank()) {
                onlineStreamJob?.cancel()
                onlineStreamRequestId.incrementAndGet()
                isResolvingOnlineStream = false
                val cachedSong = placeholderSong.copy(localUri = cachedUri)
                playDirectSong(cachedSong, listOf(cachedSong))
                return
            }
        }

        // Cancel any previous in-flight online stream request & pause current track immediately
        onlineStreamJob?.cancel()
        val reqId = onlineStreamRequestId.incrementAndGet()
        isResolvingOnlineStream = true
        mediaService?.pause()
        audioPlayerEngine.pause()

        val initialStatus = if (_appLanguage.value == com.example.util.AppLanguage.ENGLISH) {
            "Loading original track..."
        } else {
            "جارِ تجهيز الأغنية الأصلية..."
        }

        // Show immediate loading and buffering state for user
        _playbackPositionMs.value = 0L
        _playerState.update {
            it.copy(
                currentSong = placeholderSong,
                queue = listOf(placeholderSong),
                currentQueueIndex = 0,
                currentPositionMs = 0L,
                durationMs = durationMs,
                isPlaying = false,
                isBuffering = true,
                streamPreparationProgress = 0.08f,
                streamPreparationStatus = initialStatus,
                errorMessage = null
            )
        }

        // Fetch lyrics immediately in parallel while the original audio stream is resolving
        loadLyricsForSong(placeholderSong, force = true)

        onlineStreamJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val directStreamUrl = com.example.download.OnlineStreamResolver.resolveStreamUrl(
                    youtubeUrl = result.url,
                    title = result.title,
                    artist = result.artist,
                    context = context,
                    onProgress = { progress, status ->
                        if (reqId == onlineStreamRequestId.get()) {
                            _playerState.update {
                                it.copy(
                                    isBuffering = true,
                                    streamPreparationProgress = progress,
                                    streamPreparationStatus = status
                                )
                            }
                        }
                    },
                    expectedDurationMs = durationMs
                )
                if (reqId != onlineStreamRequestId.get()) return@launch
                if (!directStreamUrl.isNullOrBlank()) {
                    val playableSong = placeholderSong.copy(localUri = directStreamUrl)
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        if (reqId != onlineStreamRequestId.get()) return@withContext
                        isResolvingOnlineStream = false
                        _playerState.update {
                            it.copy(
                                streamPreparationProgress = null,
                                streamPreparationStatus = null
                            )
                        }
                        playDirectSong(playableSong, listOf(playableSong))
                    }
                } else {
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        if (reqId != onlineStreamRequestId.get()) return@withContext
                        isResolvingOnlineStream = false
                        _playerState.update {
                            it.copy(
                                isBuffering = false,
                                streamPreparationProgress = null,
                                streamPreparationStatus = null,
                                errorMessage = if (_appLanguage.value == com.example.util.AppLanguage.ENGLISH) {
                                    "Could not load the original audio stream. Please try again."
                                } else {
                                    "تعذر تشغيل البث المباشر لهذا المقطع. يرجى إعادة المحاولة."
                                }
                            )
                        }
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.e("MusicViewModel", "Stream playback error", e)
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    if (reqId != onlineStreamRequestId.get()) return@withContext
                    isResolvingOnlineStream = false
                    _playerState.update {
                        it.copy(
                            isBuffering = false,
                            streamPreparationProgress = null,
                            streamPreparationStatus = null,
                            errorMessage = if (_appLanguage.value == com.example.util.AppLanguage.ENGLISH) {
                                "Stream error: ${e.localizedMessage}"
                            } else {
                                "تعذر تشغيل البث: ${e.localizedMessage}"
                            }
                        )
                    }
                }
            }
        }
    }

    fun playYouTubeStream(result: YouTubeSearchResult) = playYouTubeSearchResult(result)

    /**
     * Favorites an online track cleanly while enforcing the On-Device Library Rule:
     * - If the track is already on this device, marks it favorite immediately.
     * - Otherwise downloads it to public device storage first and marks it favorite on completion,
     *   so ZERO un-downloaded ghost rows ever enter the local Library.
     */
    fun addOnlineTrackToFavorites(result: YouTubeSearchResult) {
        viewModelScope.launch(Dispatchers.IO) {
            val cacheManager = com.example.cache.StreamAudioCacheManager.getInstance(context)
            val existing: Song? = repository.getAllSongsOnce().find { song: Song ->
                val songYtId = AudioDownloadManager.extractYouTubeId(song.sourceUrl)
                val itemYtId = AudioDownloadManager.extractYouTubeId(result.url)
                val matches = (itemYtId != null && songYtId == itemYtId) ||
                    AudioDownloadManager.isSameTitle(song.title, result.title)
                matches && isLocalAudioAccessible(song.localUri, cacheManager)
            }
            if (existing != null) {
                if (!existing.isFavorite) {
                    toggleFavorite(existing)
                }
            } else {
                downloadYouTubeResult(result, "mp3") { downloadedSong ->
                    if (!downloadedSong.isFavorite) {
                        toggleFavorite(downloadedSong)
                    }
                }
            }
        }
    }

    /**
     * Update custom artwork for any song
     */
    fun updateSongArtwork(songId: Long, customCoverUri: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val song = repository.getSongById(songId)
            if (song != null) {
                val updated = song.copy(coverUri = customCoverUri)
                repository.updateSong(updated)
            }
        }
    }

    /**
     * Search lyrics candidates to display a list for user selection
     */
    suspend fun searchLyricsCandidates(query: String): List<com.example.model.LyricsCandidate> {
        return lyricsService.searchCandidates(query)
    }

    /**
     * Apply a specific candidate selected by user from the search results
     */
    fun applyLyricsCandidate(candidate: com.example.model.LyricsCandidate) {
        val currentSong = _playerState.value.currentSong ?: return
        lyricsFetchJob?.cancel()
        val reqId = lyricsRequestId.incrementAndGet()
        viewModelScope.launch {
            val result = lyricsService.applyCandidate(
                songId = currentSong.id,
                originalTitle = currentSong.title,
                originalArtist = currentSong.artist,
                candidate = candidate
            )
            if (reqId == lyricsRequestId.get() && _playerState.value.currentSong?.id == currentSong.id) {
                _lyricsState.value = result
            }
        }
    }

    /**
     * Clear and remove cached lyrics for current song so user can reset or re-search
     */
    fun clearLyrics() {
        val currentSong = _playerState.value.currentSong ?: return
        lyricsFetchJob?.cancel()
        lyricsService.clearLyricsForSong(
            songId = currentSong.id,
            title = currentSong.title,
            artist = currentSong.artist,
            album = currentSong.album
        )
        _lyricsState.value = LyricsState(
            songId = currentSong.id,
            songTitle = currentSong.title,
            artist = currentSong.artist,
            album = currentSong.album,
            isLoading = false,
            isSynced = false,
            lines = emptyList(),
            plainLyrics = "",
            errorMessage = "تم حذف الكلمات. يمكنك البحث واختيار كلمات جديدة أو كتابتها يدوياً."
        )
    }

    /**
     * Retry loading lyrics manually for current song
     */
    fun retryLoadLyrics() {
        val currentSong = _playerState.value.currentSong ?: return
        lyricsService.clearLyricsForSong(currentSong.id, currentSong.title, currentSong.artist, currentSong.album)
        loadLyricsForSong(currentSong, force = true)
    }

    /**
     * Perform custom search query for lyrics (e.g., custom song title or artist)
     */
    fun searchLyricsCustom(query: String) {
        val currentSong = _playerState.value.currentSong ?: return
        lyricsFetchJob?.cancel()
        val reqId = lyricsRequestId.incrementAndGet()
        _lyricsState.value = LyricsState(
            songId = currentSong.id,
            songTitle = currentSong.title,
            artist = currentSong.artist,
            album = currentSong.album,
            isLoading = true,
            isSynced = false,
            lines = emptyList(),
            plainLyrics = "",
            errorMessage = null
        )

        lyricsFetchJob = viewModelScope.launch {
            val result = lyricsService.getLyrics(
                songId = currentSong.id,
                title = currentSong.title,
                artist = currentSong.artist,
                album = currentSong.album,
                durationMs = currentSong.durationMs,
                customQuery = query
            )
            if (reqId == lyricsRequestId.get() && _playerState.value.currentSong?.id == currentSong.id) {
                _lyricsState.value = result
            }
        }
    }

    /**
     * Imports lyrics from any lyrics website URL (Genius, Musixmatch, AZLyrics, Letras,
     * Lyrics.com, LyricsTranslate, Arabic sites like Kalemat/Fnanen/Mawaly, raw .lrc, etc.)
     */
    fun importLyricsFromUrl(url: String) {
        val currentSong = _playerState.value.currentSong ?: return
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) return

        lyricsFetchJob?.cancel()
        val reqId = lyricsRequestId.incrementAndGet()
        _lyricsState.value = LyricsState(
            songId = currentSong.id,
            songTitle = currentSong.title,
            artist = currentSong.artist,
            album = currentSong.album,
            isLoading = true,
            isSynced = false,
            lines = emptyList(),
            plainLyrics = "",
            errorMessage = null
        )

        lyricsFetchJob = viewModelScope.launch {
            val result = lyricsService.importLyricsFromUrl(
                songId = currentSong.id,
                title = currentSong.title,
                artist = currentSong.artist,
                url = cleanUrl,
                durationMs = currentSong.durationMs,
                album = currentSong.album
            )
            if (reqId == lyricsRequestId.get() && _playerState.value.currentSong?.id == currentSong.id) {
                _lyricsState.value = result
            }
        }
    }

    /**
     * Save user typed/pasted custom lyrics directly for current song
     */
    fun saveCustomLyrics(rawLyrics: String) {
        val currentSong = _playerState.value.currentSong ?: return
        val reqId = lyricsRequestId.incrementAndGet()
        viewModelScope.launch {
            val result = lyricsService.saveCustomLyrics(
                songId = currentSong.id,
                title = currentSong.title,
                artist = currentSong.artist,
                rawLyrics = rawLyrics,
                album = currentSong.album,
                durationMs = currentSong.durationMs
            )
            if (reqId == lyricsRequestId.get() && _playerState.value.currentSong?.id == currentSong.id) {
                _lyricsState.value = result
            }
        }
    }

    private fun isLocalAudioAccessible(
        localUri: String,
        cacheManager: com.example.cache.StreamAudioCacheManager
    ): Boolean {
        return com.example.util.PublicMusicStorageHelper.isAudioUriPlayableOnDevice(
            context = context,
            uriOrPath = localUri,
            cacheManager = cacheManager
        )
    }

    /**
     * FIX 2: True Atomic Multi-Layer Permanent Delete.
     * Removes the song from EVERY layer (Player/Queue, Disk File + Artwork, Stream Cache,
     * Download Tasks, Room DB + Playlist Cross-Refs + Deleted Blocklist, AND Firestore Cloud).
     */
    fun deleteSong(song: Song) {
        viewModelScope.launch(Dispatchers.IO) {
            val currentPlaying = _playerState.value.currentSong
            val isCurrentlyPlaying = currentPlaying != null && (
                currentPlaying.id == song.id ||
                    (song.localUri.isNotBlank() && currentPlaying.localUri == song.localUri) ||
                    (!song.sourceUrl.isNullOrBlank() && currentPlaying.sourceUrl == song.sourceUrl)
                )

            if (isCurrentlyPlaying) {
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    val svc = mediaService
                    if (svc != null) {
                        svc.stopPlayback()
                    } else {
                        audioPlayerEngine.stop()
                    }
                    _playbackPositionMs.value = 0L
                    _playerState.update {
                        it.copy(
                            currentSong = null,
                            isPlaying = false,
                            isBuffering = false,
                            currentPositionMs = 0L,
                            durationMs = 0L,
                            queue = it.queue.filterNot { q -> q.id == song.id || (song.localUri.isNotBlank() && q.localUri == song.localUri) }
                        )
                    }
                }
            } else {
                _playerState.update {
                    it.copy(
                        queue = it.queue.filterNot { q -> q.id == song.id || (song.localUri.isNotBlank() && q.localUri == song.localUri) }
                    )
                }
            }

            // 1. Physically delete audio file (+ .dur sidecar) & extracted per-file artwork from app storage
            com.example.util.PublicMusicStorageHelper.deleteAudioFile(context, song.localUri)
            if (song.localUri.isNotBlank() && !song.localUri.startsWith("http", true) && !song.localUri.startsWith("content://", true)) {
                val f = File(song.localUri.removePrefix("file://"))
                runCatching { File(f.parentFile, "${f.name}.dur").delete() }
            }
            val cover = song.coverUri
            if (!cover.isNullOrBlank() && cover.contains("/track_art/")) {
                runCatching { File(cover.removePrefix("file://")).delete() }
            }

            // 2. Purge any cached stream copy for this track
            com.example.cache.StreamAudioCacheManager.getInstance(context).removeCachedTrack(song)

            // 3. Remove from active/completed download tasks
            downloadManager.removeTaskForSong(song)
            if (!song.sourceUrl.isNullOrBlank()) {
                downloadManager.removeTaskByUrl(song.sourceUrl)
            }
            if (_lastDownloadedSong.value?.id == song.id) {
                _lastDownloadedSong.value = null
            }

            // 4. Delete atomically from Room DB (songs + playlist_songs) & add to persistent deleted_songs blocklist
            repository.deleteSong(song)

            // 5. Permanently delete from Firestore cloud (`users/{uid}/library` AND `users/{uid}/favorites`)
            val userId = _userProfile.value.id
            if (_userProfile.value.isSignedIn && userId.isNotBlank()) {
                firestoreSync.deleteSongPermanentlyFromCloud(userId, song)
            }

            refreshStorageStats()
        }
    }

    /**
     * Exact-Match Download for a Search Result: preserves original YouTube title & artist verbatim,
     * locks download to the selected videoId/track, and verifies duration & container integrity.
     */
    fun downloadYouTubeResult(
        result: YouTubeSearchResult,
        format: String = "mp3",
        onCompleted: ((Song) -> Unit)? = null
    ) {
        downloadUrlDirectly(
            rawUrl = result.url,
            format = format,
            expectedTitle = result.title.trim(),
            expectedArtist = result.artist.trim().ifBlank { "YouTube" },
            expectedDurationMs = parseDurationStringToMs(result.duration),
            expectedCoverUri = result.thumbnailUrl,
            onCompleted = onCompleted
        )
    }

    /**
     * Downloads an unsaved Song from Search, Library, Playlists, Home, or NowPlaying.
     * Uses its sourceUrl directly if present, or finds the verified official audio source automatically.
     */
    fun downloadSong(song: Song, onCompleted: ((Song) -> Unit)? = null) {
        val cacheManager = com.example.cache.StreamAudioCacheManager.getInstance(context)
        if (song.isDownloaded && isLocalAudioAccessible(song.localUri, cacheManager)) {
            _lastDownloadedSong.value = song
            _downloadStatusText.value = if (_appLanguage.value == com.example.util.AppLanguage.ENGLISH) {
                "'${song.title}' is already downloaded in your library!"
            } else {
                "الأغنية '${song.title}' محملة بالفعل في مكتبتك الموسيقية!"
            }
            onCompleted?.invoke(song)
            return
        }

        val directCandidateUrl = listOfNotNull(
            song.sourceUrl?.trim()?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) },
            song.localUri.trim().takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
        ).firstOrNull()

        if (!directCandidateUrl.isNullOrBlank()) {
            downloadUrlDirectly(
                rawUrl = directCandidateUrl,
                format = "mp3",
                expectedTitle = song.title.trim(),
                expectedArtist = song.artist.trim(),
                expectedDurationMs = song.durationMs,
                expectedCoverUri = song.coverUri ?: song.artworkUrl,
                onCompleted = { downloaded ->
                    syncCurrentSongDownloadedState(song, downloaded)
                    onCompleted?.invoke(downloaded)
                }
            )
            return
        }

        val dedupeKey = "song_lookup_${song.id}_${song.title.lowercase()}"
        if (!inFlightDownloads.add(dedupeKey)) return

        viewModelScope.launch(Dispatchers.IO) {
            try {
                _isDownloading.value = true
                _analyzeError.value = null
                _downloadStatusText.value = if (_appLanguage.value == com.example.util.AppLanguage.ENGLISH) {
                    "Finding official audio source..."
                } else {
                    "جاري البحث عن المصدر الصوتي الأصلي..."
                }
                val cleanArtist = song.artist.takeUnless { com.example.util.ArtistNormalizer.isUnknownArtist(it) }.orEmpty()
                val query = listOf(cleanArtist, song.title).filter { it.isNotBlank() }.joinToString(" ").trim()
                val rawCandidates = youTubeSearchEngine.searchRawCandidates(query, com.example.model.MusicResultType.SONGS)
                val verified = com.example.util.SearchRanker.selectBestVerifiedCandidate(
                    candidates = rawCandidates,
                    expectedTitle = song.title,
                    expectedArtist = cleanArtist.ifBlank { null },
                    expectedDurationMs = song.durationMs
                ) ?: rawCandidates.firstOrNull()

                if (verified == null) {
                    _isDownloading.value = downloadManager.activeTasksFlow.value.values.any { it.status == DownloadStatus.DOWNLOADING }
                    _analyzeError.value = if (_appLanguage.value == com.example.util.AppLanguage.ENGLISH) {
                        "Could not find a matching downloadable audio source for '${song.title}'."
                    } else {
                        "تعذر العثور على مصدر صوتي متطابق لتحميل '${song.title}'."
                    }
                    return@launch
                }

                val resolvedUrl = "https://www.youtube.com/watch?v=${verified.videoId}"
                inFlightDownloads.remove(dedupeKey)
                downloadUrlDirectly(
                    rawUrl = resolvedUrl,
                    format = "mp3",
                    expectedTitle = song.title.trim(),
                    expectedArtist = song.artist.trim(),
                    expectedDurationMs = song.durationMs.takeIf { it > 0L } ?: (verified.durationSeconds * 1000L),
                    expectedCoverUri = (song.coverUri ?: song.artworkUrl)?.takeIf { it.isNotBlank() } ?: verified.thumbnailUrl,
                    onCompleted = { downloaded ->
                        syncCurrentSongDownloadedState(song, downloaded)
                        onCompleted?.invoke(downloaded)
                    }
                )
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                _isDownloading.value = downloadManager.activeTasksFlow.value.values.any { it.status == DownloadStatus.DOWNLOADING }
                _analyzeError.value = e.localizedMessage ?: "فشل التحميل، يرجى المحاولة مرة أخرى"
            } finally {
                inFlightDownloads.remove(dedupeKey)
            }
        }
    }

    private fun syncCurrentSongDownloadedState(original: Song?, downloaded: Song) {
        _playerState.update { state ->
            val current = state.currentSong
            val matchesCurrent = current != null && (
                (original != null && current.id == original.id) ||
                    current.id == downloaded.id ||
                    (!downloaded.sourceUrl.isNullOrBlank() && current.sourceUrl == downloaded.sourceUrl) ||
                    AudioDownloadManager.isSameTitle(current.title, downloaded.title)
                )
            val updatedQueue = state.queue.map { q ->
                val matchesQueue = (original != null && q.id == original.id) ||
                    q.id == downloaded.id ||
                    (!downloaded.sourceUrl.isNullOrBlank() && q.sourceUrl == downloaded.sourceUrl)
                if (matchesQueue) {
                    q.copy(
                        isDownloaded = true,
                        localUri = downloaded.localUri,
                        localFilePath = downloaded.localFilePath,
                        fileSize = downloaded.fileSize
                    )
                } else q
            }
            state.copy(
                currentSong = if (matchesCurrent && current != null) {
                    current.copy(
                        isDownloaded = true,
                        localUri = downloaded.localUri,
                        localFilePath = downloaded.localFilePath,
                        fileSize = downloaded.fileSize
                    )
                } else current,
                queue = updatedQueue
            )
        }
    }

    // Direct single-click URL Download with duplicate & double-tap race prevention
    fun downloadUrlDirectly(
        rawUrl: String,
        format: String = "mp3",
        onCompleted: ((Song) -> Unit)? = null,
        expectedTitle: String? = null,
        expectedArtist: String? = null,
        expectedDurationMs: Long = 0L,
        expectedCoverUri: String? = null
    ) {
        val cleanUrl = rawUrl.trim()
        if (cleanUrl.isBlank()) return

        val dedupeKey = AudioDownloadManager.extractYouTubeId(cleanUrl) ?: cleanUrl.lowercase()
        if (!inFlightDownloads.add(dedupeKey)) {
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cacheManager = com.example.cache.StreamAudioCacheManager.getInstance(context)
                // 1. Check if song already exists in library and has REAL validated audio bytes on disk
                val existing = repository.findExistingSong(sourceUrl = cleanUrl)
                val isActuallyOnDisk = existing != null && existing.isDownloaded && isLocalAudioAccessible(existing.localUri, cacheManager)

                if (isActuallyOnDisk && existing != null) {
                    _lastDownloadedSong.value = existing
                    _downloadStatusText.value = "الأغنية '${existing.title}' محملة بالفعل في مكتبتك الموسيقية!"
                    onCompleted?.invoke(existing)
                    return@launch
                }

                _isDownloading.value = true
                _downloadStatusText.value = "جاري بدء التحميل..."
                _analyzeError.value = null

                val result = downloadManager.downloadDirectUrl(
                    rawUrl = cleanUrl,
                    format = format,
                    expectedTitle = expectedTitle,
                    expectedArtist = expectedArtist,
                    expectedDurationMs = expectedDurationMs,
                    expectedCoverUri = expectedCoverUri,
                    onStatusUpdate = { status ->
                        _downloadStatusText.value = status
                    },
                    onProgress = { progress, downloaded, total ->
                        _downloadProgress.value = progress
                        val mbDownloaded = downloaded / (1024.0 * 1024.0)
                        if (total > 0) {
                            val mbTotal = total / (1024.0 * 1024.0)
                            _downloadStatusText.value = String.format("تم تحميل %.1f ميجابايت من %.1f (%.0f%%)", mbDownloaded, mbTotal, progress * 100)
                        } else if (downloaded > 0) {
                            _downloadStatusText.value = String.format("تم تحميل %.1f ميجابايت", mbDownloaded)
                        }
                    }
                )

                // Re-evaluate global downloading state from active task manager
                val isAnyDownloading = downloadManager.activeTasksFlow.value.values.any { it.status == DownloadStatus.DOWNLOADING }
                _isDownloading.value = isAnyDownloading

                result.onSuccess { downloadedSong ->
                    _lastDownloadedSong.value = downloadedSong
                    syncCurrentSongDownloadedState(null, downloadedSong)
                    _downloadStatusText.value = if (_appLanguage.value == com.example.util.AppLanguage.ENGLISH) {
                        "Saved to Device Storage (Music/Tunify) — ${downloadedSong.title}"
                    } else {
                        "تم الحفظ في ملفات الجهاز (Music/Tunify) — ${downloadedSong.title}"
                    }
                    refreshStorageStats()
                    // FIX 2: Never push downloaded tracks into cloud library history so old ghost rows never pile up
                    onCompleted?.invoke(downloadedSong)
                }.onFailure { error ->
                    _analyzeError.value = error.localizedMessage ?: "فشل التحميل، يرجى التحقق من الرابط"
                }
            } finally {
                inFlightDownloads.remove(dedupeKey)
            }
        }
    }

    /**
     * Batch multi-download for multiple URLs at the same time, skipping any already downloaded
     */
    fun downloadMultipleUrls(urls: List<String>, format: String = "mp3") {
        viewModelScope.launch(Dispatchers.IO) {
            val candidateUrls = urls.map { it.trim() }.filter { it.isNotBlank() }.distinct()
            for (url in candidateUrls) {
                val existing = repository.findExistingSong(sourceUrl = url)
                if (existing == null) {
                    downloadUrlDirectly(url, format)
                }
            }
        }
    }

    /**
     * Batch multi-download for multiple YouTube search results simultaneously, skipping already downloaded
     */
    fun downloadMultipleYouTubeTracks(tracks: List<YouTubeSearchResult>, format: String = "mp3") {
        viewModelScope.launch(Dispatchers.IO) {
            val candidateTracks = tracks.filter { it.url.isNotBlank() }.distinctBy { it.url }
            for (track in candidateTracks) {
                val existing = repository.findExistingSong(sourceUrl = track.url, title = track.title, artist = track.artist)
                if (existing == null) {
                    downloadYouTubeResult(track, format)
                }
            }
        }
    }

    fun clearFailedDownloads() {
        downloadManager.clearFailedTasks()
    }

    fun removeDownloadTask(taskId: String) {
        downloadManager.removeTask(taskId)
    }

    // URL Analyze flow
    fun analyzeUrl(url: String) {
        _isAnalyzing.value = true
        _analyzeError.value = null
        _analyzedMedia.value = null

        viewModelScope.launch {
            val result = downloadManager.analyzeUrl(url)
            _isAnalyzing.value = false
            result.onSuccess { analyzed ->
                _analyzedMedia.value = analyzed
            }.onFailure { error ->
                _analyzeError.value = error.localizedMessage ?: "تعذر قراءة الرابط"
            }
        }
    }

    fun startDownload(analyzed: AnalyzedMedia, onCompleted: ((Song) -> Unit)? = null) {
        downloadUrlDirectly(rawUrl = analyzed.url, format = analyzed.extension, onCompleted = onCompleted)
    }

    fun importFromLocalDevice(uri: Uri, displayName: String, size: Long, onCompleted: ((Song) -> Unit)? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val inputStream = context.contentResolver.openInputStream(uri)
                if (inputStream == null) {
                    _analyzeError.value = "تعذر فتح الملف المحدد"
                    return@launch
                }
                val result = downloadManager.importFromInputStream(inputStream, displayName, size)
                result.onSuccess { song ->
                    _lastDownloadedSong.value = song
                    refreshStorageStats()
                    onCompleted?.invoke(song)
                }.onFailure { e ->
                    _analyzeError.value = e.localizedMessage
                }
            } catch (e: Exception) {
                _analyzeError.value = "فشل الاستيراد: ${e.localizedMessage}"
            }
        }
    }

    fun scanDeviceStorageForAudio(force: Boolean = false) {
        val hasDoneInitialScan = prefs.getBoolean("has_completed_initial_storage_scan", false)
        if (force || !hasDoneInitialScan) {
            AudioScannerService.startScan(context, forceRebuildArtwork = force)
            prefs.edit().putBoolean("has_completed_initial_storage_scan", true).apply()
        }
    }

    fun clearAnalyzeState() {
        _analyzedMedia.value = null
        _analyzeError.value = null
        _lastDownloadedSong.value = null
        _downloadStatusText.value = ""
    }

    // ==================== SPOTIFY PLAYLIST IMPORTER & BATCH DOWNLOADER ====================

    fun updateSpotifyPlaylistInputUrl(url: String) {
        _spotifyImportState.update {
            it.copy(
                inputUrl = url,
                fetchError = if (it.inputUrl != url) null else it.fetchError
            )
        }
    }

    fun updateSpotifyTargetPlaylistName(name: String) {
        _spotifyImportState.update { it.copy(targetPlaylistName = name) }
    }

    fun fetchSpotifyPlaylist(rawUrl: String = _spotifyImportState.value.inputUrl) {
        val cleanInput = rawUrl.trim()
        spotifyBatchJob?.cancel()
        spotifyFetchJob?.cancel()
        spotifyFixSearchJob?.cancel()
        spotifySingleFixJobs.values.forEach { it.cancel() }
        spotifySingleFixJobs.clear()
        isSpotifyBatchPaused.value = false

        val isArabic = _appLanguage.value == com.example.util.AppLanguage.ARABIC
        _spotifyTrackProgress.value = emptyMap()
        _spotifyImportState.update {
            it.copy(
                inputUrl = cleanInput,
                isFetchingPlaylist = true,
                fetchedTrackCount = 0,
                totalExpectedTracks = null,
                fetchError = null,
                statusBanner = null
            )
        }

        spotifyFetchJob = viewModelScope.launch(Dispatchers.IO) {
            val result = com.example.download.SpotifyPlaylistParser.fetchPlaylist(
                rawInput = cleanInput,
                isArabic = isArabic,
                onProgress = { fetched, total ->
                    _spotifyImportState.update {
                        it.copy(
                            fetchedTrackCount = fetched,
                            totalExpectedTracks = total
                        )
                    }
                }
            )
            when (result) {
                is com.example.download.SpotifyPlaylistFetchResult.Success -> {
                    val pl = result.playlist
                    val items = pl.tracks.mapIndexed { idx, track ->
                        com.example.model.SpotifyPlaylistTrackItem(
                            id = track.uid,
                            index = idx,
                            title = track.title,
                            artist = track.artist,
                            durationMs = track.durationMs,
                            isSelected = true,
                            status = com.example.model.SpotifyTrackImportStatus.PENDING
                        )
                    }
                    _spotifyImportState.value = com.example.model.SpotifyPlaylistImportState(
                        inputUrl = cleanInput,
                        isFetchingPlaylist = false,
                        fetchedTrackCount = items.size,
                        totalExpectedTracks = items.size,
                        fetchError = null,
                        playlistId = pl.playlistId,
                        playlistTitle = pl.title,
                        targetPlaylistName = pl.title,
                        playlistSubtitle = pl.subtitle,
                        coverUrl = pl.coverUrl,
                        tracks = items,
                        runState = com.example.model.SpotifyBatchRunState.PREVIEW,
                        createdPlaylistId = null,
                        statusBanner = null
                    )
                }
                is com.example.download.SpotifyPlaylistFetchResult.Error -> {
                    _spotifyImportState.update {
                        it.copy(
                            isFetchingPlaylist = false,
                            fetchError = result.message
                        )
                    }
                }
            }
        }
    }

    fun toggleSpotifyTrackSelection(trackId: String) {
        val st = _spotifyImportState.value
        if (st.runState == com.example.model.SpotifyBatchRunState.RUNNING ||
            st.runState == com.example.model.SpotifyBatchRunState.PAUSED
        ) {
            return
        }
        _spotifyImportState.update { state ->
            state.copy(
                tracks = state.tracks.map { item ->
                    if (item.id == trackId) item.copy(isSelected = !item.isSelected) else item
                }
            )
        }
    }

    fun selectAllSpotifyTracks(selected: Boolean) {
        val st = _spotifyImportState.value
        if (st.runState == com.example.model.SpotifyBatchRunState.RUNNING ||
            st.runState == com.example.model.SpotifyBatchRunState.PAUSED
        ) {
            return
        }
        _spotifyImportState.update { state ->
            state.copy(
                tracks = state.tracks.map { item -> item.copy(isSelected = selected) }
            )
        }
    }

    fun startSpotifyBatchDownload() {
        val state = _spotifyImportState.value
        val toRunIds = state.tracks
            .filter {
                it.isSelected && it.status != com.example.model.SpotifyTrackImportStatus.SAVED
            }
            .map { it.id }
            .toSet()
        if (toRunIds.isEmpty()) return
        launchSpotifyBatchForItems(toRunIds)
    }

    fun pauseSpotifyBatchDownload() {
        if (_spotifyImportState.value.runState != com.example.model.SpotifyBatchRunState.RUNNING) return
        isSpotifyBatchPaused.value = true
        val isArabic = _appLanguage.value == com.example.util.AppLanguage.ARABIC
        _spotifyImportState.update {
            it.copy(
                runState = com.example.model.SpotifyBatchRunState.PAUSED,
                statusBanner = if (isArabic) {
                    "تم إيقاف التحميل المتسلسل مؤقتاً"
                } else {
                    "Batch download paused"
                }
            )
        }
    }

    fun resumeSpotifyBatchDownload() {
        val state = _spotifyImportState.value
        if (state.runState != com.example.model.SpotifyBatchRunState.PAUSED) return
        isSpotifyBatchPaused.value = false
        val isArabic = _appLanguage.value == com.example.util.AppLanguage.ARABIC
        _spotifyImportState.update {
            it.copy(
                runState = com.example.model.SpotifyBatchRunState.RUNNING,
                statusBanner = if (isArabic) {
                    "جاري استكمال التحميل..."
                } else {
                    "Resuming batch download..."
                }
            )
        }
        if (spotifyBatchJob?.isActive != true) {
            val remainingIds = state.tracks
                .filter {
                    it.isSelected &&
                        (it.status == com.example.model.SpotifyTrackImportStatus.PENDING ||
                            it.status == com.example.model.SpotifyTrackImportStatus.MATCHING ||
                            it.status == com.example.model.SpotifyTrackImportStatus.DOWNLOADING)
                }
                .map { it.id }
                .toSet()
            if (remainingIds.isNotEmpty()) {
                launchSpotifyBatchForItems(remainingIds)
            }
        }
    }

    fun cancelSpotifyBatchDownload() {
        spotifyBatchJob?.cancel()
        spotifyBatchJob = null
        isSpotifyBatchPaused.value = false
        _spotifyTrackProgress.value = emptyMap()
        val isArabic = _appLanguage.value == com.example.util.AppLanguage.ARABIC
        _spotifyImportState.update { state ->
            state.copy(
                runState = com.example.model.SpotifyBatchRunState.CANCELLED,
                tracks = state.tracks.map { item ->
                    if (item.status == com.example.model.SpotifyTrackImportStatus.MATCHING ||
                        item.status == com.example.model.SpotifyTrackImportStatus.DOWNLOADING
                    ) {
                        item.copy(
                            status = com.example.model.SpotifyTrackImportStatus.PENDING,
                            progress = 0f
                        )
                    } else {
                        item
                    }
                },
                statusBanner = if (isArabic) {
                    "تم إلغاء القائمة المتبقية (الأغاني المحفوظة بقيت في مكتبتك)"
                } else {
                    "Remaining queue cancelled (saved tracks remain in your library)"
                }
            )
        }
    }

    fun retryFailedSpotifyTracks() {
        val state = _spotifyImportState.value
        val failedIds = state.tracks
            .filter {
                it.isSelected &&
                    (it.status == com.example.model.SpotifyTrackImportStatus.FAILED ||
                        it.status == com.example.model.SpotifyTrackImportStatus.NEEDS_REVIEW)
            }
            .map { it.id }
            .toSet()
        if (failedIds.isEmpty()) return

        _spotifyImportState.update { s ->
            s.copy(
                tracks = s.tracks.map { item ->
                    if (item.id in failedIds) {
                        item.copy(
                            status = com.example.model.SpotifyTrackImportStatus.PENDING,
                            progress = 0f,
                            errorMessage = null
                        )
                    } else item
                }
            )
        }
        launchSpotifyBatchForItems(failedIds)
    }

    fun retrySingleSpotifyTrack(trackId: String) {
        val state = _spotifyImportState.value
        val target = state.tracks.firstOrNull { it.id == trackId } ?: return
        if (target.status == com.example.model.SpotifyTrackImportStatus.SAVED ||
            target.status == com.example.model.SpotifyTrackImportStatus.MATCHING ||
            target.status == com.example.model.SpotifyTrackImportStatus.DOWNLOADING
        ) {
            return
        }

        updateSpotifyTrackItem(trackId) { item ->
            item.copy(
                isSelected = true,
                status = com.example.model.SpotifyTrackImportStatus.PENDING,
                progress = 0f,
                errorMessage = null
            )
        }
        if (spotifyBatchJob?.isActive != true) {
            launchSpotifyBatchForItems(setOf(trackId))
        }
    }

    fun resetSpotifyBatchImport() {
        spotifyFetchJob?.cancel()
        spotifyBatchJob?.cancel()
        spotifyFixSearchJob?.cancel()
        spotifySingleFixJobs.values.forEach { it.cancel() }
        spotifySingleFixJobs.clear()
        isSpotifyBatchPaused.value = false
        _spotifyTrackProgress.value = emptyMap()
        _spotifyImportState.value = com.example.model.SpotifyPlaylistImportState()
    }

    fun openSpotifyFixMatch(trackId: String) {
        val state = _spotifyImportState.value
        val track = state.tracks.firstOrNull { it.id == trackId } ?: return
        if (track.status == com.example.model.SpotifyTrackImportStatus.MATCHING ||
            track.status == com.example.model.SpotifyTrackImportStatus.DOWNLOADING
        ) {
            return
        }

        spotifyFixSearchJob?.cancel()
        val cleanDefaultQuery = com.example.util.SpotifyTrackMatcher
            .buildCleanSearchQuery(track.title, track.artist)
            .ifBlank { "${track.artist} ${track.title}".trim() }
        val preloaded = track.suggestedCandidates.take(4)

        _spotifyImportState.update {
            it.copy(
                fixMatchState = com.example.model.SpotifyFixMatchState(
                    trackId = track.id,
                    trackIndex = track.index,
                    trackTitle = track.title,
                    trackArtist = track.artist,
                    trackDurationMs = track.durationMs,
                    searchQuery = cleanDefaultQuery,
                    isSearching = preloaded.isEmpty(),
                    candidates = preloaded,
                    errorMessage = null
                )
            )
        }

        if (preloaded.isEmpty()) {
            searchSpotifyFixMatchCandidates(queryOverride = cleanDefaultQuery)
        }
    }

    fun closeSpotifyFixMatch() {
        spotifyFixSearchJob?.cancel()
        spotifyFixSearchJob = null
        _spotifyImportState.update { it.copy(fixMatchState = null) }
    }

    fun updateSpotifyFixMatchQuery(query: String) {
        _spotifyImportState.update { state ->
            val currentFix = state.fixMatchState ?: return@update state
            state.copy(
                fixMatchState = currentFix.copy(
                    searchQuery = query,
                    errorMessage = null
                )
            )
        }
    }

    fun searchSpotifyFixMatchCandidates(queryOverride: String? = null) {
        val fixState = _spotifyImportState.value.fixMatchState ?: return
        val query = (queryOverride ?: fixState.searchQuery).trim()
        if (query.isBlank()) return

        spotifyFixSearchJob?.cancel()
        val isArabic = _appLanguage.value == com.example.util.AppLanguage.ARABIC
        val targetTrackId = fixState.trackId

        _spotifyImportState.update { state ->
            val current = state.fixMatchState ?: return@update state
            if (current.trackId != targetTrackId) return@update state
            state.copy(
                fixMatchState = current.copy(
                    searchQuery = query,
                    isSearching = true,
                    errorMessage = null
                )
            )
        }

        spotifyFixSearchJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val rawCandidates = youTubeSearchEngine.searchRawCandidates(query, MusicResultType.SONGS)
                val cleanDefault = com.example.util.SpotifyTrackMatcher
                    .buildCleanSearchQuery(fixState.trackTitle, fixState.trackArtist)

                val displayCandidates: List<YouTubeSearchResult> = if (rawCandidates.isNotEmpty()) {
                    if (query.equals(cleanDefault, ignoreCase = true)) {
                        val eval = com.example.util.SpotifyTrackMatcher.evaluateTrackMatch(
                            candidates = rawCandidates,
                            expectedTitle = fixState.trackTitle,
                            expectedArtist = fixState.trackArtist,
                            expectedDurationMs = fixState.trackDurationMs,
                            autoLimit = 3,
                            pickerLimit = 4
                        )
                        eval.topPickerCandidates
                            .ifEmpty { rawCandidates.take(4) }
                            .map { com.example.util.SearchRanker.toDisplayResult(it, MusicResultType.SONGS) }
                    } else {
                        rawCandidates
                            .take(4)
                            .map { com.example.util.SearchRanker.toDisplayResult(it, MusicResultType.SONGS) }
                    }
                } else {
                    youTubeSearchEngine.search(query, MusicResultType.SONGS)
                        .getOrNull()
                        ?.take(4)
                        .orEmpty()
                }

                _spotifyImportState.update { state ->
                    val updatedTracks = if (displayCandidates.isNotEmpty()) {
                        state.tracks.map { item ->
                            if (item.id == targetTrackId) {
                                item.copy(suggestedCandidates = displayCandidates)
                            } else item
                        }
                    } else {
                        state.tracks
                    }
                    val currentFix = state.fixMatchState
                    val updatedFix = if (currentFix != null && currentFix.trackId == targetTrackId) {
                        currentFix.copy(
                            isSearching = false,
                            candidates = displayCandidates,
                            errorMessage = null
                        )
                    } else {
                        currentFix
                    }
                    state.copy(
                        tracks = updatedTracks,
                        fixMatchState = updatedFix
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w("MusicViewModel", "Fix match search failed", e)
                _spotifyImportState.update { state ->
                    val currentFix = state.fixMatchState
                    val updatedFix = if (currentFix != null && currentFix.trackId == targetTrackId) {
                        currentFix.copy(
                            isSearching = false,
                            errorMessage = if (isArabic) {
                                "تعذر البحث الآن، حاول مرة أخرى"
                            } else {
                                "Search failed — please try again"
                            }
                        )
                    } else {
                        currentFix
                    }
                    state.copy(fixMatchState = updatedFix)
                }
            }
        }
    }

    fun selectSpotifyFixMatchCandidate(trackId: String, candidate: YouTubeSearchResult) {
        val snapshot = _spotifyImportState.value
        val trackItem = snapshot.tracks.firstOrNull { it.id == trackId } ?: return
        val isArabic = _appLanguage.value == com.example.util.AppLanguage.ARABIC

        spotifyFixSearchJob?.cancel()
        spotifyFixSearchJob = null
        spotifySingleFixJobs[trackId]?.cancel()

        val previousSavedSongId = trackItem.savedSongId
        val targetUrl = "https://www.youtube.com/watch?v=${candidate.id}"

        _spotifyImportState.update { state ->
            state.copy(
                fixMatchState = null,
                tracks = state.tracks.map { item ->
                    if (item.id == trackId) {
                        item.copy(
                            isSelected = true,
                            status = com.example.model.SpotifyTrackImportStatus.DOWNLOADING,
                            matchedVideoId = candidate.id,
                            matchedSourceLabel = candidate.artist,
                            progress = 0.1f,
                            errorMessage = null
                        )
                    } else item
                }
            )
        }

        val job = viewModelScope.launch(Dispatchers.IO) {
            try {
                val targetPlaylistId = ensureSpotifyImportPlaylistCreated(
                    snapshot = _spotifyImportState.value,
                    isArabic = isArabic
                )
                val cacheManager = com.example.cache.StreamAudioCacheManager.getInstance(context)

                // Reuse if this exact picked videoId is already downloaded & playable locally
                val existingByUrl = repository.findExistingSong(sourceUrl = targetUrl)
                if (existingByUrl != null &&
                    existingByUrl.isDownloaded &&
                    isLocalAudioAccessible(existingByUrl.localUri, cacheManager)
                ) {
                    if (previousSavedSongId != null && previousSavedSongId != existingByUrl.id) {
                        repository.removeSongFromPlaylist(targetPlaylistId, previousSavedSongId)
                    }
                    repository.addSongToPlaylist(targetPlaylistId, existingByUrl.id)
                    updateSpotifyTrackItem(trackId) {
                        it.copy(
                            isSelected = true,
                            status = com.example.model.SpotifyTrackImportStatus.SAVED,
                            progress = 1f,
                            matchedVideoId = candidate.id,
                            matchedSourceLabel = candidate.artist,
                            savedSongId = existingByUrl.id,
                            errorMessage = null
                        )
                    }
                    _spotifyImportState.update { s ->
                        val updatedBanner = if (s.runState != com.example.model.SpotifyBatchRunState.RUNNING) {
                            if (isArabic) "تم استبدال وحفظ «${trackItem.title}»" else "Replaced & saved \"${trackItem.title}\""
                        } else s.statusBanner
                        s.copy(statusBanner = updatedBanner)
                    }
                    refreshStorageStats()
                    return@launch
                }

                val parsedCandSec = candidate.duration.trim()
                    .split(":")
                    .mapNotNull { it.toLongOrNull() }
                    .fold(0L) { acc, part -> acc * 60L + part }
                val expectedDurMs = when {
                    parsedCandSec > 0L -> parsedCandSec * 1000L
                    trackItem.durationMs > 0L -> trackItem.durationMs
                    else -> 0L
                }

                var lastFixTickMs = 0L
                val dlResult = downloadManager.downloadDirectUrl(
                    rawUrl = targetUrl,
                    format = "mp3",
                    expectedTitle = trackItem.title,
                    expectedArtist = trackItem.artist,
                    expectedDurationMs = expectedDurMs,
                    expectedCoverUri = candidate.thumbnailUrl.ifBlank { snapshot.coverUrl },
                    onProgress = { p, _, _ ->
                        val now = System.currentTimeMillis()
                        if (now - lastFixTickMs >= 150L || p >= 0.99f) {
                            lastFixTickMs = now
                            updateSpotifyTrackProgress(trackId, p.coerceIn(0.1f, 0.99f))
                        }
                    }
                )
                clearSpotifyTrackProgress(trackId)

                if (dlResult.isSuccess) {
                    val savedSong = dlResult.getOrThrow()
                    if (previousSavedSongId != null && previousSavedSongId != savedSong.id) {
                        repository.removeSongFromPlaylist(targetPlaylistId, previousSavedSongId)
                    }
                    repository.addSongToPlaylist(targetPlaylistId, savedSong.id)
                    syncCurrentSongDownloadedState(null, savedSong)
                    _lastDownloadedSong.value = savedSong
                    updateSpotifyTrackItem(trackId) {
                        it.copy(
                            isSelected = true,
                            status = com.example.model.SpotifyTrackImportStatus.SAVED,
                            progress = 1f,
                            matchedVideoId = candidate.id,
                            matchedSourceLabel = candidate.artist,
                            savedSongId = savedSong.id,
                            errorMessage = null
                        )
                    }
                    _spotifyImportState.update { s ->
                        val updatedBanner = if (s.runState != com.example.model.SpotifyBatchRunState.RUNNING) {
                            if (isArabic) "تم تحميل وحفظ «${trackItem.title}»" else "Downloaded & saved \"${trackItem.title}\""
                        } else s.statusBanner
                        s.copy(statusBanner = updatedBanner)
                    }
                    refreshStorageStats()
                } else {
                    val err = dlResult.exceptionOrNull()?.localizedMessage
                    updateSpotifyTrackItem(trackId) {
                        it.copy(
                            status = com.example.model.SpotifyTrackImportStatus.FAILED,
                            progress = 0f,
                            errorMessage = err ?: if (isArabic) {
                                "فشل تنزيل النسخة المختارة، حاول نسخة أخرى"
                            } else {
                                "Selected source failed — try another match"
                            }
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.e("MusicViewModel", "Fix match download error", e)
                updateSpotifyTrackItem(trackId) {
                    it.copy(
                        status = com.example.model.SpotifyTrackImportStatus.FAILED,
                        progress = 0f,
                        errorMessage = e.localizedMessage
                    )
                }
            } finally {
                spotifySingleFixJobs.remove(trackId)
            }
        }
        spotifySingleFixJobs[trackId] = job
    }

    private suspend fun ensureSpotifyImportPlaylistCreated(
        snapshot: com.example.model.SpotifyPlaylistImportState,
        isArabic: Boolean
    ): Long {
        _spotifyImportState.value.createdPlaylistId?.let { return it }
        return spotifyPlaylistCreateMutex.withLock {
            _spotifyImportState.value.createdPlaylistId?.let { return@withLock it }
            val playlistName = snapshot.targetPlaylistName.trim()
                .ifBlank { snapshot.playlistTitle.trim() }
                .ifBlank { if (isArabic) "قائمة Spotify مستوردة" else "Imported Spotify Playlist" }
            val playlistDesc = snapshot.playlistSubtitle.ifBlank { "Spotify Playlist" }
            val newId = repository.createPlaylist(playlistName, playlistDesc)
            val userId = _userProfile.value.id
            if (_userProfile.value.isSignedIn && userId.isNotBlank()) {
                firestoreSync.syncPlaylist(
                    userId,
                    Playlist(
                        id = newId,
                        name = playlistName,
                        description = playlistDesc,
                        createdAt = System.currentTimeMillis(),
                        coverUri = snapshot.coverUrl
                    )
                )
            }
            _spotifyImportState.update { it.copy(createdPlaylistId = newId) }
            newId
        }
    }

    private fun launchSpotifyBatchForItems(itemIdsToRun: Set<String>) {
        spotifyBatchJob?.cancel()
        isSpotifyBatchPaused.value = false
        val isArabic = _appLanguage.value == com.example.util.AppLanguage.ARABIC

        _spotifyImportState.update {
            it.copy(
                runState = com.example.model.SpotifyBatchRunState.RUNNING,
                statusBanner = if (isArabic) {
                    "جاري مطابقة الصوت الأصلي والتحميل (حد أقصى أغنيتين بالتوازي)..."
                } else {
                    "Matching official audio & downloading (max 2 concurrent)..."
                },
                tracks = it.tracks.map { item ->
                    if (item.id in itemIdsToRun) {
                        item.copy(
                            status = com.example.model.SpotifyTrackImportStatus.PENDING,
                            progress = 0f,
                            errorMessage = null
                        )
                    } else {
                        item
                    }
                }
            )
        }

        spotifyBatchJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val snapshot = _spotifyImportState.value
                val playlistName = snapshot.targetPlaylistName.trim()
                    .ifBlank { snapshot.playlistTitle.trim() }
                    .ifBlank { if (isArabic) "قائمة Spotify مستوردة" else "Imported Spotify Playlist" }

                val targetPlaylistId = ensureSpotifyImportPlaylistCreated(snapshot, isArabic)

                // Strictly controlled 2-worker Channel queue: avoids spawning 1,500+ coroutines at once
                val orderedIds = _spotifyImportState.value.tracks
                    .filter { it.id in itemIdsToRun }
                    .map { it.id }

                val queueChannel = Channel<String>(orderedIds.size.coerceAtLeast(1))
                for (itemId in orderedIds) {
                    queueChannel.trySend(itemId)
                }
                queueChannel.close()

                coroutineScope {
                    val workerCount = minOf(2, orderedIds.size.coerceAtLeast(1))
                    repeat(workerCount) {
                        launch {
                            for (itemId in queueChannel) {
                                processSingleSpotifyTrack(
                                    itemId = itemId,
                                    playlistId = targetPlaylistId,
                                    playlistCoverFallback = snapshot.coverUrl,
                                    isArabic = isArabic
                                )
                            }
                        }
                    }
                }

                _spotifyTrackProgress.value = emptyMap()
                val finalState = _spotifyImportState.value
                if (finalState.runState != com.example.model.SpotifyBatchRunState.CANCELLED) {
                    val saved = finalState.savedCount
                    val total = finalState.selectedCount
                    val needsReview = finalState.needsReviewCount
                    val failed = finalState.failedCount
                    val banner = if (isArabic) {
                        when {
                            failed == 0 && needsReview == 0 ->
                                "اكتمل التحميل! تم حفظ $saved من $total أغنية وإضافتها لقائمة \"$playlistName\""
                            needsReview > 0 && failed == 0 ->
                                "تم حفظ $saved من $total — و$needsReview بحاجة لمراجعة يدوية (اضغط تعديل)"
                            else ->
                                "تم حفظ $saved من $total ($needsReview مراجعة، $failed فشل)"
                        }
                    } else {
                        when {
                            failed == 0 && needsReview == 0 ->
                                "Complete! Saved $saved/$total tracks to \"$playlistName\""
                            needsReview > 0 && failed == 0 ->
                                "Saved $saved/$total — $needsReview need review (tap Fix Match)"
                            else ->
                                "Saved $saved/$total ($needsReview review, $failed failed)"
                        }
                    }
                    _spotifyImportState.update {
                        it.copy(
                            runState = com.example.model.SpotifyBatchRunState.COMPLETED,
                            statusBanner = banner
                        )
                    }
                    refreshStorageStats()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.e("MusicViewModel", "Spotify batch job error", e)
                _spotifyImportState.update {
                    it.copy(
                        runState = com.example.model.SpotifyBatchRunState.COMPLETED,
                        statusBanner = e.localizedMessage
                    )
                }
            }
        }
    }

    private suspend fun awaitSpotifyBatchUnpaused() {
        while (isSpotifyBatchPaused.value) {
            delay(150L)
        }
    }

    private suspend fun processSingleSpotifyTrack(
        itemId: String,
        playlistId: Long,
        playlistCoverFallback: String?,
        isArabic: Boolean
    ) {
        awaitSpotifyBatchUnpaused()
        val item = _spotifyImportState.value.tracks.firstOrNull { it.id == itemId } ?: return
        val cacheManager = com.example.cache.StreamAudioCacheManager.getInstance(context)

        // 1. Check if this exact song is already downloaded & playable on device
        val existingLocal = findExistingPlayableLocalSongForSpotify(
            title = item.title,
            spotifyArtists = item.artist,
            expectedDurationMs = item.durationMs,
            cacheManager = cacheManager
        )
        if (existingLocal != null) {
            repository.addSongToPlaylist(playlistId, existingLocal.id)
            clearSpotifyTrackProgress(itemId)
            updateSpotifyTrackItem(itemId) {
                it.copy(
                    status = com.example.model.SpotifyTrackImportStatus.SAVED,
                    progress = 1f,
                    savedSongId = existingLocal.id,
                    matchedSourceLabel = if (isArabic) "موجود بالفعل على الجهاز" else "Already in Library",
                    errorMessage = null
                )
            }
            return
        }

        // 2. Match via extended queries + strict gating + clean fallback
        updateSpotifyTrackItem(itemId) {
            it.copy(
                status = com.example.model.SpotifyTrackImportStatus.MATCHING,
                progress = 0.08f,
                errorMessage = null
            )
        }

        val matchResult = findVerifiedOriginalsForSpotifyTrack(item)
        val pickerResults = matchResult.topPickerCandidates.map {
            com.example.util.SearchRanker.toDisplayResult(it, MusicResultType.SONGS)
        }

        val verifiedCandidates = matchResult.verifiedForAutoDownload
        awaitSpotifyBatchUnpaused()

        // 3. Locked videoId Download (up to 4 candidates) -> Multi-engine scsearch/SoundCloud/Audius recovery
        var lastErrorMsg: String? = null
        for (candidate in verifiedCandidates.take(4)) {
            awaitSpotifyBatchUnpaused()
            val targetUrl = "https://www.youtube.com/watch?v=${candidate.videoId}"

            val existingByUrl = repository.findExistingSong(sourceUrl = targetUrl)
            if (existingByUrl != null && existingByUrl.isDownloaded && isLocalAudioAccessible(existingByUrl.localUri, cacheManager)) {
                repository.addSongToPlaylist(playlistId, existingByUrl.id)
                clearSpotifyTrackProgress(itemId)
                updateSpotifyTrackItem(itemId) {
                    it.copy(
                        status = com.example.model.SpotifyTrackImportStatus.SAVED,
                        progress = 1f,
                        matchedVideoId = candidate.videoId,
                        matchedSourceLabel = candidate.rawChannel,
                        savedSongId = existingByUrl.id,
                        suggestedCandidates = pickerResults,
                        errorMessage = null
                    )
                }
                return
            }

            updateSpotifyTrackProgress(itemId, 0.1f)
            updateSpotifyTrackItem(itemId) {
                it.copy(
                    status = com.example.model.SpotifyTrackImportStatus.DOWNLOADING,
                    matchedVideoId = candidate.videoId,
                    matchedSourceLabel = candidate.rawChannel,
                    progress = 0.1f,
                    suggestedCandidates = pickerResults,
                    errorMessage = null
                )
            }

            var lastProgressEmitMs = 0L
            val dlResult = downloadManager.downloadDirectUrl(
                rawUrl = targetUrl,
                format = "mp3",
                expectedTitle = item.title,
                expectedArtist = item.artist,
                expectedDurationMs = item.durationMs.takeIf { it > 0L } ?: (candidate.durationSeconds * 1000L),
                expectedCoverUri = candidate.thumbnailUrl.ifBlank { playlistCoverFallback },
                onProgress = { p, _, _ ->
                    val now = System.currentTimeMillis()
                    if (now - lastProgressEmitMs >= 150L || p >= 0.99f) {
                        lastProgressEmitMs = now
                        updateSpotifyTrackProgress(itemId, p.coerceIn(0.1f, 0.99f))
                    }
                },
                enableFallbackSearch = false
            )

            if (dlResult.isSuccess) {
                val savedSong = dlResult.getOrThrow()
                clearSpotifyTrackProgress(itemId)
                repository.addSongToPlaylist(playlistId, savedSong.id)
                syncCurrentSongDownloadedState(null, savedSong)
                _lastDownloadedSong.value = savedSong
                updateSpotifyTrackItem(itemId) {
                    it.copy(
                        status = com.example.model.SpotifyTrackImportStatus.SAVED,
                        progress = 1f,
                        matchedVideoId = candidate.videoId,
                        matchedSourceLabel = candidate.rawChannel,
                        savedSongId = savedSong.id,
                        suggestedCandidates = pickerResults,
                        errorMessage = null
                    )
                }
                return
            } else {
                lastErrorMsg = dlResult.exceptionOrNull()?.localizedMessage
            }
        }

        // 4. Multi-engine direct recovery (SoundCloud / Audius / Clean YouTube search) before failing
        if (item.title.isNotBlank()) {
            awaitSpotifyBatchUnpaused()
            val scQuery = com.example.util.SpotifyTrackMatcher.buildCleanSearchQuery(item.title, item.artist)
            val fallbackUri = "scsearch:$scQuery"
            updateSpotifyTrackProgress(itemId, 0.15f)
            updateSpotifyTrackItem(itemId) {
                it.copy(
                    status = com.example.model.SpotifyTrackImportStatus.DOWNLOADING,
                    matchedSourceLabel = if (isArabic) "محرك صوتي بديل" else "Alternate Audio Engine",
                    progress = 0.15f,
                    suggestedCandidates = pickerResults,
                    errorMessage = null
                )
            }
            var lastScProgressMs = 0L
            val scResult = downloadManager.downloadDirectUrl(
                rawUrl = fallbackUri,
                format = "mp3",
                expectedTitle = item.title,
                expectedArtist = item.artist,
                expectedDurationMs = item.durationMs,
                expectedCoverUri = playlistCoverFallback,
                onProgress = { p, _, _ ->
                    val now = System.currentTimeMillis()
                    if (now - lastScProgressMs >= 150L || p >= 0.99f) {
                        lastScProgressMs = now
                        updateSpotifyTrackProgress(itemId, p.coerceIn(0.15f, 0.99f))
                    }
                }
            )
            if (scResult.isSuccess) {
                val savedSong = scResult.getOrThrow()
                clearSpotifyTrackProgress(itemId)
                repository.addSongToPlaylist(playlistId, savedSong.id)
                syncCurrentSongDownloadedState(null, savedSong)
                _lastDownloadedSong.value = savedSong
                updateSpotifyTrackItem(itemId) {
                    it.copy(
                        status = com.example.model.SpotifyTrackImportStatus.SAVED,
                        progress = 1f,
                        matchedSourceLabel = if (isArabic) "تم الحفظ (محرك بديل)" else "Saved (Alt Engine)",
                        savedSongId = savedSong.id,
                        suggestedCandidates = pickerResults,
                        errorMessage = null
                    )
                }
                return
            } else if (lastErrorMsg.isNullOrBlank()) {
                lastErrorMsg = scResult.exceptionOrNull()?.localizedMessage
            }
        }

        clearSpotifyTrackProgress(itemId)
        if (matchResult.needsReview || verifiedCandidates.isEmpty()) {
            updateSpotifyTrackItem(itemId) {
                it.copy(
                    status = com.example.model.SpotifyTrackImportStatus.NEEDS_REVIEW,
                    progress = 0f,
                    suggestedCandidates = pickerResults,
                    errorMessage = if (isArabic) {
                        "تطابق غير مؤكد — اضغط تعديل لاختيار النسخة الصحيحة"
                    } else {
                        "Match unclear — tap Fix Match to choose"
                    }
                )
            }
            return
        }

        updateSpotifyTrackItem(itemId) {
            it.copy(
                status = com.example.model.SpotifyTrackImportStatus.FAILED,
                progress = 0f,
                suggestedCandidates = pickerResults,
                errorMessage = lastErrorMsg ?: if (isArabic) {
                    "فشل تنزيل الصوت، اضغط للمحاولة مجدداً"
                } else {
                    "Audio download failed — tap to retry"
                }
            )
        }
    }

    private suspend fun findVerifiedOriginalsForSpotifyTrack(
        item: com.example.model.SpotifyPlaylistTrackItem
    ): com.example.util.SpotifyTrackMatchResult {
        val queries = com.example.util.SpotifyTrackMatcher.buildExtendedSearchQueries(item.title, item.artist)
        val combined = linkedMapOf<String, com.example.util.SearchRanker.RawSearchCandidate>()

        for (query in queries.take(4)) {
            val batch = runCatching {
                youTubeSearchEngine.searchRawCandidates(query, MusicResultType.SONGS, preserveExactQuery = true)
            }.getOrDefault(emptyList())
            batch.forEach { combined.putIfAbsent(it.videoId, it) }

            val eval = com.example.util.SpotifyTrackMatcher.evaluateTrackMatch(
                candidates = combined.values.toList(),
                expectedTitle = item.title,
                expectedArtist = item.artist,
                expectedDurationMs = item.durationMs,
                autoLimit = 4,
                pickerLimit = 4
            )
            if (!eval.needsReview && eval.verifiedForAutoDownload.isNotEmpty()) {
                return eval
            }
        }

        val finalEval = com.example.util.SpotifyTrackMatcher.evaluateTrackMatch(
            candidates = combined.values.toList(),
            expectedTitle = item.title,
            expectedArtist = item.artist,
            expectedDurationMs = item.durationMs,
            autoLimit = 4,
            pickerLimit = 4
        )
        if (!finalEval.needsReview && finalEval.verifiedForAutoDownload.isNotEmpty()) {
            return finalEval
        }

        // Clean fallback for valid official music videos / label channels slightly past strict bar
        val relaxedClean = com.example.util.SpotifyTrackMatcher.selectRelaxedCleanFallback(
            candidates = combined.values.toList(),
            expectedTitle = item.title,
            expectedArtist = item.artist,
            expectedDurationMs = item.durationMs,
            limit = 4
        )
        if (relaxedClean.isNotEmpty()) {
            return finalEval.copy(
                verifiedForAutoDownload = relaxedClean,
                needsReview = false
            )
        }

        return finalEval
    }

    private suspend fun findExistingPlayableLocalSongForSpotify(
        title: String,
        spotifyArtists: String,
        expectedDurationMs: Long,
        cacheManager: com.example.cache.StreamAudioCacheManager
    ): Song? {
        val coreTitle = com.example.util.SpotifyTrackMatcher.extractCoreTitle(title)
        val artistAliases = com.example.util.ArtistNormalizer.bilingualEquivalents(spotifyArtists)

        return repository.getAllSongsOnce().firstOrNull { song ->
            if (!song.isDownloaded || !isLocalAudioAccessible(song.localUri, cacheManager)) {
                return@firstOrNull false
            }
            val titleMatches = AudioDownloadManager.isSameTitle(song.title, title) ||
                (coreTitle.isNotBlank() && AudioDownloadManager.isSameTitle(song.title, coreTitle))
            if (!titleMatches) {
                return@firstOrNull false
            }
            if (expectedDurationMs > 25_000L && song.durationMs > 25_000L) {
                if (kotlin.math.abs(song.durationMs - expectedDurationMs) > 20_000L) {
                    return@firstOrNull false
                }
            }
            com.example.util.ArtistNormalizer.isSameArtist(song.artist, spotifyArtists) ||
                artistAliases.any { alias ->
                    com.example.util.ArtistNormalizer.isSameArtist(song.artist, alias)
                }
        }
    }

    private fun updateSpotifyTrackProgress(itemId: String, progress: Float) {
        _spotifyTrackProgress.update { current ->
            val prev = current[itemId]
            if (prev != null && kotlin.math.abs(prev - progress) < 0.01f) {
                current
            } else {
                current + (itemId to progress)
            }
        }
    }

    private fun clearSpotifyTrackProgress(itemId: String) {
        _spotifyTrackProgress.update { current ->
            if (itemId in current) current - itemId else current
        }
    }

    private fun updateSpotifyTrackItem(
        itemId: String,
        transform: (com.example.model.SpotifyPlaylistTrackItem) -> com.example.model.SpotifyPlaylistTrackItem
    ) {
        _spotifyImportState.update { state ->
            val idx = state.tracks.indexOfFirst { it.id == itemId }
            if (idx < 0) return@update state
            val mutable = state.tracks.toMutableList()
            mutable[idx] = transform(mutable[idx])
            state.copy(tracks = mutable)
        }
    }

    // Playlists
    fun createPlaylist(name: String, description: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            val id = repository.createPlaylist(name.trim(), description.trim())
            val userId = _userProfile.value.id
            val newPlaylist = Playlist(
                id = id,
                name = name.trim(),
                description = description.trim(),
                createdAt = System.currentTimeMillis()
            )
            firestoreSync.syncPlaylist(userId, newPlaylist)
        }
    }

    fun deletePlaylist(playlistId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deletePlaylist(playlistId)
            val userId = _userProfile.value.id
            firestoreSync.deletePlaylist(userId, playlistId)
        }
    }

    fun addSongToPlaylist(playlistId: Long, songId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.addSongToPlaylist(playlistId, songId)
        }
    }

    fun addSongToPlaylist(playlistId: Long, song: Song) {
        viewModelScope.launch(Dispatchers.IO) {
            val resolvedId = if (song.id > 0L) {
                song.id
            } else {
                val existing = song.sourceUrl?.takeIf { it.isNotBlank() }?.let {
                    repository.findExistingSong(sourceUrl = it)
                } ?: repository.findExistingSong(title = song.title, artist = song.artist)
                existing?.id ?: repository.insertSong(song)
            }
            if (resolvedId > 0L) {
                repository.addSongToPlaylist(playlistId, resolvedId)
            }
        }
    }

    fun removeSongFromPlaylist(playlistId: Long, songId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.removeSongFromPlaylist(playlistId, songId)
        }
    }

    fun getSongsForPlaylist(playlistId: Long) = repository.getSongsForPlaylist(playlistId)

    // ==================== SOCIAL, UPDATES & ADMIN FORWARDERS ====================

    fun checkForUpdates(customGitHubRepo: String? = null, manualCheck: Boolean = true) {
        socialCoordinator.checkForUpdates(customGitHubRepo, manualCheck)
    }

    fun dismissUpdateBanner() {
        socialCoordinator.dismissUpdateBanner()
    }

    fun triggerUpdateDownload(onFeedback: (String) -> Unit) {
        socialCoordinator.triggerUpdateDownload(onFeedback)
    }

    fun openInstallPermissionSettings() {
        socialCoordinator.openInstallPermissionSettings()
    }

    fun dismissInstallPermissionPrompt() {
        socialCoordinator.dismissInstallPermissionPrompt()
    }

    fun resumePendingApkInstall(onFeedback: (String) -> Unit = {}) {
        socialCoordinator.resumePendingApkInstall(onFeedback)
    }


    fun dismissBroadcastBanner(broadcastId: String) {
        socialCoordinator.dismissBroadcastBanner(broadcastId)
    }

    fun markNotificationRead(id: String) {
        socialCoordinator.markNotificationRead(id)
    }

    fun markAllNotificationsRead() {
        socialCoordinator.markAllNotificationsRead()
    }

    fun updateFriendSearchQuery(query: String) {
        socialCoordinator.updateFriendSearchQuery(query)
    }

    fun searchFriends() {
        socialCoordinator.searchFriends()
    }

    fun addFriendDirectly(target: com.example.model.PublicUserProfile) {
        socialCoordinator.addFriendDirectly(target)
    }

    fun sendFriendRequest(target: com.example.model.PublicUserProfile) {
        socialCoordinator.sendFriendRequest(target)
    }

    fun acceptFriendRequest(request: com.example.model.FriendRequestModel) {
        socialCoordinator.acceptFriendRequest(request)
    }

    fun declineOrCancelFriendRequest(requestId: String) {
        socialCoordinator.declineOrCancelFriendRequest(requestId)
    }

    fun removeFriend(friendUid: String) {
        socialCoordinator.removeFriend(friendUid)
    }

    fun setShareListeningStatus(enabled: Boolean) {
        socialCoordinator.setShareListeningStatus(
            enabled = enabled,
            currentSong = _playerState.value.currentSong,
            isPlaying = _playerState.value.isPlaying
        )
    }

    fun updateMyHandle(rawHandle: String) {
        socialCoordinator.updateMyHandle(
            rawHandle = rawHandle,
            currentSong = _playerState.value.currentSong,
            isPlaying = _playerState.value.isPlaying
        )
    }

    fun clearFriendFeedback() {
        socialCoordinator.clearFriendFeedback()
    }

    fun publishAdminBroadcast(
        draft: com.example.data.firebase.BroadcastDraft,
        onSuccess: () -> Unit = {}
    ) {
        socialCoordinator.publishAdminBroadcast(draft, onSuccess)
    }

    fun deleteAdminBroadcast(broadcastId: String) {
        socialCoordinator.deleteAdminBroadcast(broadcastId)
    }

    fun publishAdminRelease(
        draft: com.example.data.firebase.AdminReleaseDraft,
        onSuccess: () -> Unit = {}
    ) {
        socialCoordinator.publishAdminRelease(draft, onSuccess)
    }

    fun deleteAdminReleaseConfig() {
        socialCoordinator.deleteAdminReleaseConfig()
    }

    fun fetchLatestGitHubReleaseForAdmin(
        repoInput: String,
        onCompleted: (Result<com.example.model.AppReleaseInfo?>) -> Unit
    ) {
        socialCoordinator.fetchLatestGitHubReleaseForAdmin(repoInput, onCompleted)
    }

    fun clearActiveUpdateAnnouncement() {
        socialCoordinator.clearActiveUpdateAnnouncement()
    }

    fun clearAdminMessage() {
        socialCoordinator.clearAdminMessage()
    }

    // ==================== USER PROFILE & COLLABORATIVE PLAYLISTS ====================

    fun openUserProfile(targetUid: String) {
        socialCoordinator.openUserProfile(
            targetUid = targetUid,
            localStats = statsSnapshot.value,
            localFollowedArtists = followedArtists.value
        )
    }

    fun closeUserProfile() {
        socialCoordinator.closeUserProfile()
    }

    fun saveOwnProfileEdits(
        displayName: String,
        handle: String,
        avatarUri: String?,
        onCompleted: (Result<UserProfile>) -> Unit
    ) {
        socialCoordinator.saveOwnProfileEdits(
            displayName = displayName,
            rawHandle = handle,
            avatarUri = avatarUri,
            currentSong = _playerState.value.currentSong,
            isPlaying = _playerState.value.isPlaying
        ) { res ->
            res.onSuccess { updated ->
                _userProfile.value = updated
                viewModelScope.launch(Dispatchers.IO) {
                    firestoreSync.saveUserProfile(updated)
                }
            }
            onCompleted(res)
        }
    }

    fun openSharedPlaylist(playlistId: String) {
        socialCoordinator.openSharedPlaylist(playlistId)
    }

    fun closeSharedPlaylist() {
        socialCoordinator.closeSharedPlaylist()
    }

    fun promoteOrSharePlaylist(
        localPlaylist: Playlist,
        localSongs: List<Song>,
        onResult: (Result<com.example.model.SharedPlaylist>) -> Unit
    ) {
        socialCoordinator.promoteOrSharePlaylist(localPlaylist, localSongs, onResult)
    }

    fun inviteFriendToSharedPlaylist(
        playlistId: String,
        friend: com.example.model.PublicUserProfile,
        onResult: (Result<Unit>) -> Unit
    ) {
        socialCoordinator.inviteFriendToSharedPlaylist(playlistId, friend, onResult)
    }

    fun joinSharedPlaylistByCode(
        rawCode: String,
        onResult: (Result<com.example.model.SharedPlaylist>) -> Unit
    ) {
        socialCoordinator.joinSharedPlaylistByCode(rawCode, onResult)
    }

    fun addSongToSharedPlaylist(
        playlistId: String,
        song: Song,
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        socialCoordinator.addSongToSharedPlaylist(playlistId, song, onResult)
    }

    fun removeTrackFromSharedPlaylist(playlistId: String, trackId: String) {
        socialCoordinator.removeTrackFromSharedPlaylist(playlistId, trackId)
    }

    fun moveTrackInSharedPlaylist(playlistId: String, fromIndex: Int, toIndex: Int) {
        socialCoordinator.moveTrackInSharedPlaylist(playlistId, fromIndex, toIndex)
    }

    fun deleteOrLeaveSharedPlaylist(playlistId: String, onDone: () -> Unit = {}) {
        socialCoordinator.deleteOrLeaveSharedPlaylist(playlistId, onDone)
    }

    fun playTrackByMetadata(title: String, artist: String, coverUrl: String = "") {
        val cleanTitle = title.trim()
        val cleanArtist = artist.trim()
        if (cleanTitle.isBlank()) return
        val localMatch = allSongs.value.firstOrNull { song ->
            AudioDownloadManager.isSameTitle(song.title, cleanTitle) &&
                (cleanArtist.isBlank() || com.example.util.ArtistNormalizer.isSameArtist(song.artist, cleanArtist))
        } ?: allSongs.value.firstOrNull { song ->
            AudioDownloadManager.isSameTitle(song.title, cleanTitle)
        }
        if (localMatch != null) {
            playSong(localMatch, listOf(localMatch))
            return
        }
        viewModelScope.launch {
            val query = listOf(cleanTitle, cleanArtist).filter { it.isNotBlank() }.joinToString(" - ")
            val res = withContext(Dispatchers.IO) {
                youTubeSearchEngine.search(query, com.example.model.MusicResultType.SONGS)
            }
            val topHit = res.getOrNull()?.firstOrNull()
            if (topHit != null) {
                playYouTubeSearchResult(
                    topHit.copy(
                        thumbnailUrl = topHit.thumbnailUrl.ifBlank { coverUrl }
                    )
                )
            } else {
                _playerState.update {
                    it.copy(
                        errorMessage = if (_appLanguage.value == com.example.util.AppLanguage.ARABIC) {
                            "تعذر العثور على الأغنية للتشغيل."
                        } else {
                            "Could not find track to play."
                        }
                    )
                }
            }
        }
    }

    fun downloadAllSongs(songs: List<Song>): Int {
        val cacheManager = com.example.cache.StreamAudioCacheManager.getInstance(context)
        val pending = songs.filter { song ->
            !(song.isDownloaded && isLocalAudioAccessible(song.localUri, cacheManager))
        }
        if (pending.isEmpty()) return 0
        viewModelScope.launch(Dispatchers.IO) {
            val limiter = Semaphore(2)
            coroutineScope {
                for (song in pending) {
                    launch {
                        limiter.withPermit {
                            val resolved = findExistingSongByMetaOrUrl(song, cacheManager)
                            if (resolved == null) {
                                withContext(Dispatchers.Main) {
                                    downloadSong(song)
                                }
                            }
                        }
                    }
                }
            }
        }
        return pending.size
    }

    private suspend fun findExistingSongByMetaOrUrl(
        song: Song,
        cacheManager: com.example.cache.StreamAudioCacheManager
    ): Song? {
        val byUrl = song.sourceUrl?.takeIf { it.isNotBlank() }?.let { repository.findExistingSong(sourceUrl = it) }
        if (byUrl != null && byUrl.isDownloaded && isLocalAudioAccessible(byUrl.localUri, cacheManager)) return byUrl
        val byMeta = repository.findExistingSong(title = song.title, artist = song.artist)
        if (byMeta != null && byMeta.isDownloaded && isLocalAudioAccessible(byMeta.localUri, cacheManager)) return byMeta
        return null
    }

    fun clearError() {
        _playerState.update { it.copy(errorMessage = null) }
    }

    fun clearStreamCache() {
        viewModelScope.launch(Dispatchers.IO) {
            com.example.cache.StreamAudioCacheManager.getInstance(context).clearCache()
            refreshStorageStats()
        }
    }

    fun refreshStorageStats() {
        viewModelScope.launch(Dispatchers.IO) {
            val cacheManager = com.example.cache.StreamAudioCacheManager.getInstance(context)
            val scannedDirs = com.example.util.PublicMusicStorageHelper.getPublicScanDirectories(context)

            var appMusicBytes = 0L
            var songCount = 0
            val countedKeys = mutableSetOf<String>()

            // 1. Count verified on-device songs in Room (including public MediaStore Music/Tunify & Download/Tunify URIs)
            val dbSongs = repository.getAllSongsOnce()
            for (song in dbSongs) {
                val uri = song.localUri.trim()
                if (uri.isBlank() || uri.startsWith("http", true)) continue
                if (!com.example.util.PublicMusicStorageHelper.isAudioUriPlayableOnDevice(context, uri, cacheManager)) continue
                val key = uri.removePrefix("file://")
                if (countedKeys.add(key)) {
                    val actualSize = if (song.fileSize >= 15_000L) {
                        song.fileSize
                    } else if (uri.startsWith("content://", true)) {
                        com.example.util.PublicMusicStorageHelper.verifyContentUriSize(context, Uri.parse(uri))
                    } else {
                        File(key).length()
                    }
                    appMusicBytes += actualSize.coerceAtLeast(0L)
                    songCount++
                }
            }

            // 2. Include any unscanned audio files physically sitting in public/app Tunify dirs
            for (dir in scannedDirs) {
                if (dir.exists()) {
                    val files = dir.listFiles() ?: emptyArray()
                    for (f in files) {
                        if (f.isFile && f.length() >= 15_000L && !f.name.endsWith(".tmp") && !f.name.endsWith(".dur") && countedKeys.add(f.absolutePath)) {
                            appMusicBytes += f.length()
                            songCount++
                        }
                    }
                }
            }

            var freeBytes = 0L
            var totalBytes = 0L
            try {
                val stat = StatFs(Environment.getDataDirectory().path)
                freeBytes = stat.availableBlocksLong * stat.blockSizeLong
                totalBytes = stat.blockCountLong * stat.blockSizeLong
            } catch (_: Exception) {}

            cacheManager.refreshCacheStats()
            val cacheBytes = cacheManager.cacheSizeBytes.value
            val cacheCount = cacheManager.cachedTrackCount.value

            _storageStats.value = StorageStats(
                totalAppMusicBytes = appMusicBytes,
                downloadedSongCount = songCount,
                freeStorageBytes = freeBytes,
                totalStorageBytes = totalBytes,
                streamCacheBytes = cacheBytes,
                streamCachedCount = cacheCount
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        serviceStateCollectJob?.cancel()
        serviceStateCollectJob = null
        networkCallback?.let { cb ->
            try {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                cm?.unregisterNetworkCallback(cb)
            } catch (_: Exception) {}
            networkCallback = null
        }
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        artistSpotlightJob?.cancel()
        artistSpotlightJob = null
        artistProfileJob?.cancel()
        artistProfileJob = null
        try {
            audioRoutingManager.removeRouteChangedListener(routingDeviceListener)
        } catch (_: Exception) {}
        if (isBoundToMediaService) {
            try {
                context.unbindService(mediaServiceConnection)
            } catch (e: Exception) {
                Log.w("MusicViewModel", "Error unbinding MediaPlaybackService", e)
            }
            isBoundToMediaService = false
        }
        audioPlayerEngine.release()
    }
}
