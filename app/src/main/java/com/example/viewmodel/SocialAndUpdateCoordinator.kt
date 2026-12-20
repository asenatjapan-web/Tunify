package com.example.viewmodel

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.example.data.db.FollowedArtistEntity
import com.example.data.firebase.AdminReleaseDraft
import com.example.data.firebase.BroadcastDraft
import com.example.data.firebase.SharedPlaylistRepository
import com.example.data.firebase.SocialAndBroadcastRepository
import com.example.data.firebase.TunifyAdminConfig
import com.example.model.AppReleaseInfo
import com.example.model.AppUpdateCheckState
import com.example.model.BroadcastNotification
import com.example.model.FriendRequestModel
import com.example.model.FriendUiItem
import com.example.model.FriendsState
import com.example.model.FriendshipModel
import com.example.model.LocalPushAlert
import com.example.model.Playlist
import com.example.model.PublicFollowedArtistPreview
import com.example.model.PublicUserProfile
import com.example.model.SharedPlaylist
import com.example.model.SharedPlaylistTrack
import com.example.model.Song
import com.example.model.UserProfile
import com.example.model.UserProfileDetailsState
import com.example.service.ListeningStatsSnapshot
import com.example.service.NotificationInboxStore
import com.example.service.TunifyMessagingService
import com.example.service.TunifyNotificationHelper
import com.example.update.AppUpdateManager
import com.example.util.AppLanguage
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates real-time Firestore Friends social state, App Update checking (Firestore + GitHub Releases),
 * Global Broadcasts & In-App Notification Inbox, and Authorized Admin Console actions.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SocialAndUpdateCoordinator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val socialRepo: SocialAndBroadcastRepository,
    private val sharedPlaylistRepo: SharedPlaylistRepository,
    private val inboxStore: NotificationInboxStore,
    private val languageFlow: StateFlow<AppLanguage>
) {
    private val prefs = context.applicationContext
        .getSharedPreferences("tunify_social_prefs", Context.MODE_PRIVATE)

    private val _updateState = MutableStateFlow(
        AppUpdateCheckState(
            currentVersion = BuildConfig.VERSION_NAME,
            currentVersionCode = BuildConfig.VERSION_CODE,
            githubRepo = inboxStore.getSavedGitHubRepo()
        )
    )
    val updateState: StateFlow<AppUpdateCheckState> = _updateState.asStateFlow()

    private val _broadcasts = MutableStateFlow<List<BroadcastNotification>>(emptyList())
    val broadcasts: StateFlow<List<BroadcastNotification>> = _broadcasts.asStateFlow()

    private val _localPushAlerts = MutableStateFlow(inboxStore.getLocalPushAlerts())
    val localPushAlerts: StateFlow<List<LocalPushAlert>> = _localPushAlerts.asStateFlow()

    private val _readNotificationIds = MutableStateFlow(inboxStore.getReadIds())
    val readNotificationIds: StateFlow<Set<String>> = _readNotificationIds.asStateFlow()

    private val _unreadNotificationCount = MutableStateFlow(0)
    val unreadNotificationCount: StateFlow<Int> = _unreadNotificationCount.asStateFlow()

    private val _bannerBroadcast = MutableStateFlow<BroadcastNotification?>(null)
    val bannerBroadcast: StateFlow<BroadcastNotification?> = _bannerBroadcast.asStateFlow()

    private val dismissedBannerBroadcastIds = mutableSetOf<String>()

    private val _friendsState = MutableStateFlow(FriendsState())
    val friendsState: StateFlow<FriendsState> = _friendsState.asStateFlow()

    private val _isAdminUser = MutableStateFlow(false)
    val isAdminUser: StateFlow<Boolean> = _isAdminUser.asStateFlow()

    private val _adminActionMessage = MutableStateFlow<String?>(null)
    val adminActionMessage: StateFlow<String?> = _adminActionMessage.asStateFlow()

    private val _isAdminBusy = MutableStateFlow(false)
    val isAdminBusy: StateFlow<Boolean> = _isAdminBusy.asStateFlow()

    private val _firestoreRelease = MutableStateFlow<AppReleaseInfo?>(null)
    val firestoreRelease: StateFlow<AppReleaseInfo?> = _firestoreRelease.asStateFlow()

    private val _sharedPlaylists = MutableStateFlow<List<SharedPlaylist>>(emptyList())
    val sharedPlaylists: StateFlow<List<SharedPlaylist>> = _sharedPlaylists.asStateFlow()

    private val _activeSharedPlaylist = MutableStateFlow<SharedPlaylist?>(null)
    val activeSharedPlaylist: StateFlow<SharedPlaylist?> = _activeSharedPlaylist.asStateFlow()

    private val _userProfileDetails = MutableStateFlow<UserProfileDetailsState?>(null)
    val userProfileDetails: StateFlow<UserProfileDetailsState?> = _userProfileDetails.asStateFlow()

    private var activeUser: UserProfile? = null
    private var socialObserversJob: Job? = null
    private var releaseAndBroadcastJob: Job? = null
    private var sharedPlaylistsJob: Job? = null
    private var activeSharedPlaylistJob: Job? = null
    private var lastPlaybackSignature: String? = null
    private var lastStatsSyncSignature: String? = null
    private var lastSharePref: Boolean = true
    private val deletedBroadcastIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    @Volatile
    private var lastRestBroadcastSyncMs: Long = 0L

    init {
        recomputeUnreadCount()
    }

    private fun isAr(): Boolean = languageFlow.value == AppLanguage.ARABIC

    fun onUserSignedIn(profile: UserProfile, currentSong: Song?, isPlaying: Boolean) {
        if (!profile.isSignedIn || profile.id.isBlank()) return
        val sameUser = activeUser?.id == profile.id
        activeUser = profile

        lastSharePref = prefs.getBoolean("share_listening_${profile.id}", true)
        val savedHandle = prefs.getString("custom_handle_${profile.id}", null)

        // Ensure FCM topic subscription and channels exist
        TunifyNotificationHelper.ensureChannels(context)
        TunifyMessagingService.subscribeToDefaultTopics()

        // Immediate admin visibility check (email / UID), followed by Firestore role/marker verification
        val immediateAdmin = TunifyAdminConfig.isAuthorizedAdmin(
            email = profile.email,
            uid = profile.id
        )
        _isAdminUser.value = immediateAdmin
        scope.launch(Dispatchers.IO) {
            val hasAdminDocOrRole = socialRepo.checkIsAdminDoc(profile.id)
            _isAdminUser.value = TunifyAdminConfig.isAuthorizedAdmin(
                email = profile.email,
                uid = profile.id,
                hasAdminMarkerDoc = hasAdminDocOrRole
            )
        }

        // Sync public user directory profile immediately
        scope.launch(Dispatchers.IO) {
            socialRepo.syncUserDirectoryProfile(
                uid = profile.id,
                displayName = profile.displayName,
                email = profile.email,
                avatarUrl = profile.avatarUri,
                preferredHandle = savedHandle,
                shareListeningStatus = lastSharePref,
                nowPlayingTitle = currentSong?.title.orEmpty(),
                nowPlayingArtist = currentSong?.artist.orEmpty(),
                playingNow = isPlaying && currentSong != null
            )
        }

        if (!sameUser || socialObserversJob?.isActive != true) {
            startObservers(profile.id)
        }
    }

    fun onUserSignedOut() {
        socialObserversJob?.cancel()
        socialObserversJob = null
        releaseAndBroadcastJob?.cancel()
        releaseAndBroadcastJob = null
        sharedPlaylistsJob?.cancel()
        sharedPlaylistsJob = null
        activeSharedPlaylistJob?.cancel()
        activeSharedPlaylistJob = null
        activeUser = null
        lastPlaybackSignature = null
        lastStatsSyncSignature = null
        _isAdminUser.value = false
        _friendsState.value = FriendsState()
        _sharedPlaylists.value = emptyList()
        _activeSharedPlaylist.value = null
        _userProfileDetails.value = null
        _broadcasts.value = emptyList()
        deletedBroadcastIds.clear()
        lastRestBroadcastSyncMs = 0L
        dismissedBannerBroadcastIds.clear()
        _bannerBroadcast.value = null
        _firestoreRelease.value = null
        _updateState.update { it.copy(updateAvailable = null, isDismissedForSession = false, errorMessage = null) }
        recomputeUnreadCount()
    }

    fun onProfileUpdated(profile: UserProfile, currentSong: Song?, isPlaying: Boolean) {
        if (!profile.isSignedIn || profile.id.isBlank()) return
        activeUser = profile
        scope.launch(Dispatchers.IO) {
            socialRepo.syncUserDirectoryProfile(
                uid = profile.id,
                displayName = profile.displayName,
                email = profile.email,
                avatarUrl = profile.avatarUri,
                shareListeningStatus = lastSharePref,
                nowPlayingTitle = currentSong?.title.orEmpty(),
                nowPlayingArtist = currentSong?.artist.orEmpty(),
                playingNow = isPlaying && currentSong != null
            )
        }
    }

    fun onPlaybackChanged(song: Song?, isPlaying: Boolean) {
        val user = activeUser ?: return
        if (!user.isSignedIn || user.id.isBlank()) return
        val title = song?.title.orEmpty()
        val artist = song?.artist.orEmpty()
        val sig = "${user.id}|$lastSharePref|$isPlaying|$title|$artist"
        if (sig == lastPlaybackSignature) return
        lastPlaybackSignature = sig

        scope.launch(Dispatchers.IO) {
            val res = socialRepo.updateLiveListeningStatus(
                uid = user.id,
                shareListeningStatus = lastSharePref,
                nowPlayingTitle = title,
                nowPlayingArtist = artist,
                playingNow = isPlaying && song != null
            )
            if (res.isFailure) {
                // Ensure directory document exists if update raced with first sync
                socialRepo.syncUserDirectoryProfile(
                    uid = user.id,
                    displayName = user.displayName,
                    email = user.email,
                    avatarUrl = user.avatarUri,
                    shareListeningStatus = lastSharePref,
                    nowPlayingTitle = title,
                    nowPlayingArtist = artist,
                    playingNow = isPlaying && song != null
                )
            }
        }
    }

    private fun startObservers(uid: String) {
        socialObserversJob?.cancel()
        releaseAndBroadcastJob?.cancel()
        sharedPlaylistsJob?.cancel()

        sharedPlaylistsJob = scope.launch {
            sharedPlaylistRepo.observeMySharedPlaylists(uid)
                .catch { emitIfNotCanceled(it, emptyList()) }
                .collect { list ->
                    _sharedPlaylists.value = list
                    val currentActiveId = _activeSharedPlaylist.value?.id
                    if (!currentActiveId.isNullOrBlank()) {
                        list.firstOrNull { it.id == currentActiveId }?.let { updated ->
                            _activeSharedPlaylist.value = updated
                        }
                    }
                    if (_userProfileDetails.value?.isOwnProfile == true) {
                        _userProfileDetails.update { details ->
                            details?.copy(sharedPlaylists = list)
                        }
                    }
                }
        }

        _friendsState.update { it.copy(isCommunityLoading = true) }

        socialObserversJob = scope.launch {
            launch {
                val myDirFlow = socialRepo.observeMyDirectoryProfile(uid)
                    .catch { emitIfNotCanceled(it, null) }
                val incomingFlow = socialRepo.observeIncomingFriendRequests(uid)
                    .catch { emitIfNotCanceled(it, emptyList()) }
                val outgoingFlow = socialRepo.observeOutgoingFriendRequests(uid)
                    .catch { emitIfNotCanceled(it, emptyList()) }
                val friendshipsFlow = socialRepo.observeFriendships(uid)
                    .catch { emitIfNotCanceled(it, emptyList()) }

                val friendProfilesFlow = friendshipsFlow.flatMapLatest { memberships ->
                    val friendIds = memberships.mapNotNull { it.friendUidFor(uid).takeIf(String::isNotBlank) }
                    if (friendIds.isEmpty()) flowOf(emptyMap())
                    else socialRepo.observeDirectoryUsersByIds(friendIds)
                }.catch { emitIfNotCanceled(it, emptyMap()) }

                combine(
                    myDirFlow,
                    incomingFlow,
                    outgoingFlow,
                    friendshipsFlow,
                    friendProfilesFlow
                ) { myDir, incoming, outgoing, memberships, profilesMap ->
                    val friendItems = memberships.mapNotNull { membership ->
                        val fUid = membership.friendUidFor(uid)
                        if (fUid.isBlank()) return@mapNotNull null
                        val prof = profilesMap[fUid] ?: PublicUserProfile(
                            uid = fUid,
                            displayName = "Tunify Friend"
                        )
                        FriendUiItem(
                            friendUid = fUid,
                            profile = prof,
                            friendshipId = membership.id
                        )
                    }.sortedByDescending { it.profile.playingNow }

                    Triple(myDir, incoming, Pair(outgoing, friendItems))
                }.collect { (myDir, incoming, outgoingAndFriends) ->
                    _friendsState.update { current ->
                        current.copy(
                            myDirectoryProfile = myDir ?: current.myDirectoryProfile,
                            incomingRequests = incoming,
                            outgoingRequests = outgoingAndFriends.first,
                            friends = outgoingAndFriends.second,
                            isLoading = false
                        )
                    }
                }
            }

            launch {
                socialRepo.observeCommunityUsers(uid)
                    .catch { emitIfNotCanceled(it, emptyList()) }
                    .collect { users ->
                        _friendsState.update { current ->
                            current.copy(
                                communityUsers = users,
                                isCommunityLoading = false
                            )
                        }
                    }
            }
        }

        releaseAndBroadcastJob = scope.launch {
            launch {
                socialRepo.observeReleaseConfig()
                    .catch { emitIfNotCanceled(it, null) }
                    .collect { remoteRelease ->
                        _firestoreRelease.value = remoteRelease
                        if (remoteRelease != null && remoteRelease.githubRepo.isNotBlank()) {
                            inboxStore.saveGitHubRepo(remoteRelease.githubRepo)
                            _updateState.update { it.copy(githubRepo = remoteRelease.githubRepo) }
                        }
                        evaluateAvailableUpdate(
                            firestoreRelease = remoteRelease,
                            explicitRepo = remoteRelease?.githubRepo?.takeIf { it.isNotBlank() }
                                ?: inboxStore.getSavedGitHubRepo(),
                            manualCheck = false
                        )
                    }
            }

            launch {
                socialRepo.observeBroadcasts()
                    .catch { emitIfNotCanceled(it, emptyList()) }
                    .collect { list ->
                        applyObservedBroadcasts(list, fromRest = false)
                    }
            }

            // One-shot server-authoritative REST sync so stale local SQLite cache never masks server state
            launch(Dispatchers.IO) {
                delay(350L)
                refreshServerBroadcasts()
                refreshServerReleaseConfig()
            }
        }
    }

    private fun applyObservedBroadcasts(
        list: List<BroadcastNotification>,
        fromRest: Boolean
    ) {
        val filtered = list.filter { it.id.isNotBlank() && it.id !in deletedBroadcastIds }
        if (fromRest) {
            lastRestBroadcastSyncMs = System.currentTimeMillis()
        } else if (lastRestBroadcastSyncMs > 0L && _broadcasts.value.isEmpty() && filtered.isNotEmpty()) {
            // Avoid letting an old local-cache emission resurrect broadcasts already cleared on server
            return
        }
        _broadcasts.value = filtered
        _localPushAlerts.value = inboxStore.getLocalPushAlerts()
        recomputeUnreadCount()

        val latest = filtered.firstOrNull { it.active }
        if (latest != null &&
            latest.id.isNotBlank() &&
            inboxStore.shouldNotifyBroadcast(latest.id) &&
            !inboxStore.getReadIds().contains(latest.id)
        ) {
            inboxStore.markBroadcastNotified(latest.id)
            TunifyNotificationHelper.showBroadcastNotification(
                context = context,
                broadcastId = latest.id,
                title = latest.title,
                body = latest.resolvedBody(),
                isImportant = latest.resolvedPriority().rawValue != "normal"
            )
        }
    }

    private suspend fun refreshServerBroadcasts() {
        socialRepo.fetchBroadcastsViaRest().onSuccess { serverList ->
            applyObservedBroadcasts(serverList, fromRest = true)
        }
    }

    private suspend fun refreshServerReleaseConfig() {
        socialRepo.fetchReleaseConfigViaRest().onSuccess { remoteRelease ->
            _firestoreRelease.value = remoteRelease
            if (remoteRelease != null && remoteRelease.githubRepo.isNotBlank()) {
                inboxStore.saveGitHubRepo(remoteRelease.githubRepo)
                _updateState.update { it.copy(githubRepo = remoteRelease.githubRepo) }
            }
            evaluateAvailableUpdate(
                firestoreRelease = remoteRelease,
                explicitRepo = remoteRelease?.githubRepo?.takeIf { it.isNotBlank() }
                    ?: inboxStore.getSavedGitHubRepo(),
                manualCheck = false
            )
        }
    }

    private suspend fun <T> kotlinx.coroutines.flow.FlowCollector<T>.emitIfNotCanceled(
        error: Throwable,
        fallback: T
    ) {
        if (error is CancellationException) throw error
        Log.w(TAG, "Stream error recovered safely: ${error.message}")
        emit(fallback)
    }

    // ==================== UPDATE CHECKS & DOWNLOAD FLOW ====================

    fun checkForUpdates(customGitHubRepo: String? = null, manualCheck: Boolean = true) {
        val repoToCheck = customGitHubRepo?.trim()
            ?.also {
                val norm = AppUpdateManager.normalizeGitHubRepoSlug(it)
                if (norm.isNotBlank()) {
                    inboxStore.saveGitHubRepo(norm)
                    _updateState.update { st -> st.copy(githubRepo = norm) }
                }
            }
            ?: _firestoreRelease.value?.githubRepo?.takeIf { it.isNotBlank() }
            ?: inboxStore.getSavedGitHubRepo()

        scope.launch {
            evaluateAvailableUpdate(
                firestoreRelease = _firestoreRelease.value,
                explicitRepo = repoToCheck,
                manualCheck = manualCheck
            )
        }
    }

    private suspend fun evaluateAvailableUpdate(
        firestoreRelease: AppReleaseInfo?,
        explicitRepo: String,
        manualCheck: Boolean
    ) {
        if (manualCheck) {
            _updateState.update { it.copy(isChecking = true, errorMessage = null) }
        }
        val githubRes = if (explicitRepo.isNotBlank()) {
            AppUpdateManager.fetchGitHubLatestRelease(explicitRepo)
        } else {
            Result.success(null)
        }

        val activeFirestore = firestoreRelease?.takeIf { it.isActive }
        val merged = AppUpdateManager.mergeReleaseSources(
            firestoreRelease = activeFirestore,
            githubRelease = githubRes.getOrNull()
        )

        val currentVer = BuildConfig.VERSION_NAME
        val currentCode = BuildConfig.VERSION_CODE
        val hasUpdate = merged != null &&
            merged.isActive &&
            AppUpdateManager.isNewerVersion(
                currentVersion = currentVer,
                latestVersion = merged.latestVersion,
                currentCode = currentCode,
                latestCode = merged.latestVersionCode
            )

        val errMsg = if (manualCheck && merged == null && githubRes.isFailure) {
            if (isAr()) "تعذر الاتصال بمستودع GitHub حالياً" else "Could not reach GitHub releases right now"
        } else {
            null
        }

        _updateState.update {
            it.copy(
                isChecking = false,
                updateAvailable = if (hasUpdate) merged else null,
                isDismissedForSession = if (manualCheck && hasUpdate) false else it.isDismissedForSession,
                downloadError = if (!hasUpdate) null else it.downloadError,
                errorMessage = errMsg,
                lastCheckedAtMs = System.currentTimeMillis()
            )
        }
        recomputeUnreadCount()

        if (hasUpdate && merged != null && inboxStore.shouldNotifyUpdateVersion(merged.latestVersion)) {
            inboxStore.markUpdateVersionNotified(merged.latestVersion)
            val changelog = if (isAr()) {
                merged.changelogAr.ifBlank { merged.changelogEn }
            } else {
                merged.changelogEn.ifBlank { merged.changelogAr }
            }
            TunifyNotificationHelper.showUpdateNotification(
                context = context,
                version = merged.latestVersion,
                changelog = changelog,
                isArabic = isAr()
            )
        }
    }

    fun dismissUpdateBanner() {
        _updateState.update { it.copy(isDismissedForSession = true) }
    }

    fun triggerUpdateDownload(onFeedback: (String) -> Unit) {
        val state = _updateState.value
        val release = state.updateAvailable ?: return
        if (state.isDownloadingApk) return

        val existingPath = state.downloadedApkPath
        if (!existingPath.isNullOrBlank()) {
            val cachedApk = java.io.File(existingPath)
            if (cachedApk.exists() && cachedApk.length() > 100_000L) {
                if (AppUpdateManager.canInstallApks(context)) {
                    val installRes = AppUpdateManager.launchApkInstaller(context, cachedApk, isAr())
                    installRes.onSuccess { msg -> onFeedback(msg) }
                        .onFailure { err -> onFeedback(err.localizedMessage ?: "Install failed") }
                } else {
                    _updateState.update { it.copy(needsInstallPermission = true) }
                }
                return
            }
        }

        scope.launch(Dispatchers.IO) {
            _updateState.update {
                it.copy(
                    isDownloadingApk = true,
                    downloadProgress = 0.02f,
                    downloadedBytes = 0L,
                    totalBytes = 0L,
                    downloadError = null,
                    needsInstallPermission = false
                )
            }
            val dlRes = AppUpdateManager.downloadApkInApp(
                context = context,
                release = release,
                isArabic = isAr(),
                onProgress = { pct, downloaded, total ->
                    _updateState.update {
                        it.copy(
                            isDownloadingApk = true,
                            downloadProgress = pct,
                            downloadedBytes = downloaded,
                            totalBytes = total
                        )
                    }
                }
            )
            dlRes.onSuccess { apkFile ->
                _updateState.update {
                    it.copy(
                        isDownloadingApk = false,
                        downloadProgress = 1f,
                        downloadedApkPath = apkFile.absolutePath,
                        downloadError = null
                    )
                }
                if (AppUpdateManager.canInstallApks(context)) {
                    val installRes = AppUpdateManager.launchApkInstaller(context, apkFile, isAr())
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        installRes.onSuccess { msg -> onFeedback(msg) }
                            .onFailure { err -> onFeedback(err.localizedMessage ?: "Install error") }
                    }
                } else {
                    _updateState.update { it.copy(needsInstallPermission = true) }
                }
            }.onFailure { err ->
                val msg = err.localizedMessage
                    ?: if (isAr()) "تعذر تحميل التحديث من GitHub" else "Failed to download update from GitHub"
                _updateState.update {
                    it.copy(
                        isDownloadingApk = false,
                        downloadProgress = 0f,
                        downloadError = msg
                    )
                }
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    onFeedback(msg)
                }
            }
        }
    }

    fun openInstallPermissionSettings() {
        AppUpdateManager.openInstallPermissionSettings(context)
    }

    fun dismissInstallPermissionPrompt() {
        _updateState.update { it.copy(needsInstallPermission = false) }
    }

    fun resumePendingApkInstall(onFeedback: (String) -> Unit = {}) {
        val state = _updateState.value
        val apkPath = state.downloadedApkPath ?: return
        if (!state.needsInstallPermission) return
        if (!AppUpdateManager.canInstallApks(context)) return
        val file = java.io.File(apkPath)
        _updateState.update { it.copy(needsInstallPermission = false) }
        if (file.exists()) {
            val res = AppUpdateManager.launchApkInstaller(context, file, isAr())
            res.onSuccess { msg -> onFeedback(msg) }
                .onFailure { err -> onFeedback(err.localizedMessage ?: "Install error") }
        }
    }

    // ==================== INBOX / NOTIFICATIONS ====================

    fun dismissBroadcastBanner(broadcastId: String) {
        if (broadcastId.isNotBlank()) {
            dismissedBannerBroadcastIds.add(broadcastId)
            markNotificationRead(broadcastId)
        }
    }

    fun markNotificationRead(id: String) {
        inboxStore.markAsRead(id)
        _readNotificationIds.value = inboxStore.getReadIds()
        recomputeUnreadCount()
    }

    fun markAllNotificationsRead() {
        val allIds = buildList {
            _updateState.value.updateAvailable?.let { add("update_${it.latestVersion}") }
            addAll(_broadcasts.value.map { it.id })
            addAll(_localPushAlerts.value.map { it.id })
        }
        inboxStore.markAllAsRead(allIds)
        _readNotificationIds.value = inboxStore.getReadIds()
        recomputeUnreadCount()
    }

    private fun recomputeUnreadCount() {
        val read = inboxStore.getReadIds()
        var unread = 0
        _updateState.value.updateAvailable?.let { rel ->
            if (!read.contains("update_${rel.latestVersion}")) unread++
        }
        unread += _broadcasts.value.count { it.active && it.id.isNotBlank() && !read.contains(it.id) }
        unread += _localPushAlerts.value.count { !read.contains(it.id) }
        _unreadNotificationCount.value = unread
        _bannerBroadcast.value = _broadcasts.value.firstOrNull { bc ->
            bc.active && bc.id.isNotBlank() && !read.contains(bc.id) && !dismissedBannerBroadcastIds.contains(bc.id)
        }
    }

    // ==================== FRIENDS ACTIONS ====================

    fun updateFriendSearchQuery(query: String) {
        _friendsState.update { it.copy(searchQuery = query, errorMessage = null) }
    }

    fun searchFriends() {
        val uid = activeUser?.id ?: return
        val q = _friendsState.value.searchQuery.trim()
        if (q.length < 2) {
            _friendsState.update { it.copy(searchResults = emptyList(), isSearching = false) }
            return
        }
        scope.launch(Dispatchers.IO) {
            _friendsState.update { it.copy(isSearching = true, errorMessage = null) }
            val res = socialRepo.searchUsersByQuery(q, uid)
            res.onSuccess { list ->
                _friendsState.update { it.copy(isSearching = false, searchResults = list) }
            }.onFailure { err ->
                _friendsState.update {
                    it.copy(
                        isSearching = false,
                        errorMessage = err.localizedMessage ?: if (isAr()) "تعذر البحث عن الأصدقاء" else "Search failed"
                    )
                }
            }
        }
    }

    fun sendFriendRequest(target: PublicUserProfile) {
        val user = activeUser ?: return
        val myDir = _friendsState.value.myDirectoryProfile ?: PublicUserProfile(
            uid = user.id,
            displayName = user.displayName,
            handle = SocialAndBroadcastRepository.generateDefaultHandle(user.displayName, user.email, user.id),
            inviteCode = SocialAndBroadcastRepository.generateInviteCode(user.id),
            avatarUrl = user.avatarUri.orEmpty()
        )
        scope.launch(Dispatchers.IO) {
            _friendsState.update { it.copy(isActionBusy = true, errorMessage = null, statusMessage = null) }
            val res = socialRepo.sendFriendRequest(myDir, target)
            _friendsState.update { st ->
                st.copy(
                    isActionBusy = false,
                    statusMessage = if (res.isSuccess) {
                        if (isAr()) "تم إرسال طلب الصداقة إلى ${target.displayName}" else "Friend request sent to ${target.displayName}"
                    } else null,
                    errorMessage = if (res.isFailure) {
                        if (isAr()) "تعذر إرسال طلب الصداقة" else "Could not send friend request"
                    } else null
                )
            }
        }
    }

    fun acceptFriendRequest(request: FriendRequestModel) {
        scope.launch(Dispatchers.IO) {
            _friendsState.update { it.copy(isActionBusy = true, errorMessage = null) }
            val res = socialRepo.acceptFriendRequest(request)
            _friendsState.update { st ->
                st.copy(
                    isActionBusy = false,
                    statusMessage = if (res.isSuccess) {
                        if (isAr()) "أصبحت صديقاً لـ ${request.fromName}" else "You are now friends with ${request.fromName}"
                    } else null,
                    errorMessage = if (res.isFailure) {
                        if (isAr()) "تعذر قبول الطلب" else "Could not accept request"
                    } else null
                )
            }
        }
    }

    fun declineOrCancelFriendRequest(requestId: String) {
        scope.launch(Dispatchers.IO) {
            _friendsState.update { it.copy(isActionBusy = true, errorMessage = null) }
            val res = socialRepo.declineOrCancelFriendRequest(requestId)
            _friendsState.update { st ->
                st.copy(
                    isActionBusy = false,
                    errorMessage = if (res.isFailure) {
                        if (isAr()) "تعذر تحديث الطلب" else "Could not update request"
                    } else null
                )
            }
        }
    }

    fun addFriendDirectly(target: PublicUserProfile) {
        val myUid = activeUser?.id ?: return
        if (target.uid.isBlank() || target.uid == myUid) return
        scope.launch(Dispatchers.IO) {
            _friendsState.update { it.copy(isActionBusy = true, errorMessage = null, statusMessage = null) }
            val res = socialRepo.addFriendDirectly(myUid, target.uid)
            _friendsState.update { st ->
                st.copy(
                    isActionBusy = false,
                    statusMessage = if (res.isSuccess) {
                        if (isAr()) "تمت إضافة ${target.displayName} إلى أصدقائك!" else "Added ${target.displayName} as a friend!"
                    } else null,
                    errorMessage = if (res.isFailure) {
                        if (isAr()) "تعذر إضافة الصديق" else "Could not add friend"
                    } else null
                )
            }
        }
    }

    fun removeFriend(friendUid: String) {
        val myUid = activeUser?.id ?: return
        scope.launch(Dispatchers.IO) {
            _friendsState.update { it.copy(isActionBusy = true, errorMessage = null) }
            val res = socialRepo.removeFriend(myUid, friendUid)
            _friendsState.update { st ->
                st.copy(
                    isActionBusy = false,
                    errorMessage = if (res.isFailure) {
                        if (isAr()) "تعذر إزالة الصديق" else "Could not remove friend"
                    } else null
                )
            }
        }
    }

    fun setShareListeningStatus(enabled: Boolean, currentSong: Song?, isPlaying: Boolean) {
        val user = activeUser ?: return
        lastSharePref = enabled
        prefs.edit().putBoolean("share_listening_${user.id}", enabled).apply()
        _friendsState.update { st ->
            st.copy(myDirectoryProfile = st.myDirectoryProfile?.copy(shareListeningStatus = enabled))
        }
        scope.launch(Dispatchers.IO) {
            socialRepo.updateLiveListeningStatus(
                uid = user.id,
                shareListeningStatus = enabled,
                nowPlayingTitle = currentSong?.title.orEmpty(),
                nowPlayingArtist = currentSong?.artist.orEmpty(),
                playingNow = isPlaying && currentSong != null
            )
        }
    }

    fun updateMyHandle(rawHandle: String, currentSong: Song?, isPlaying: Boolean) {
        val user = activeUser ?: return
        val clean = SocialAndBroadcastRepository.normalizeHandle(rawHandle)
        if (clean.length < 3) {
            _friendsState.update {
                it.copy(
                    errorMessage = if (isAr()) "المعرّف يجب أن يكون 3 أحرف إنجليزية أو أرقام على الأقل"
                    else "Handle must be at least 3 valid characters"
                )
            }
            return
        }
        prefs.edit().putString("custom_handle_${user.id}", clean).apply()
        scope.launch(Dispatchers.IO) {
            val res = socialRepo.syncUserDirectoryProfile(
                uid = user.id,
                displayName = user.displayName,
                email = user.email,
                avatarUrl = user.avatarUri,
                preferredHandle = clean,
                shareListeningStatus = lastSharePref,
                nowPlayingTitle = currentSong?.title.orEmpty(),
                nowPlayingArtist = currentSong?.artist.orEmpty(),
                playingNow = isPlaying && currentSong != null
            )
            res.onSuccess { updated ->
                _friendsState.update {
                    it.copy(
                        myDirectoryProfile = updated,
                        statusMessage = if (isAr()) "تم تحديث المعرّف إلى @${updated.handle}" else "Updated handle to @${updated.handle}"
                    )
                }
            }.onFailure {
                _friendsState.update {
                    it.copy(errorMessage = if (isAr()) "تعذر حفظ المعرّف" else "Could not update handle")
                }
            }
        }
    }

    fun clearFriendFeedback() {
        _friendsState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    // ==================== ADMIN CONSOLE ACTIONS ====================

    fun publishAdminBroadcast(draft: BroadcastDraft, onSuccess: () -> Unit = {}) {
        val user = activeUser
        if (user == null || !_isAdminUser.value) {
            _adminActionMessage.value = if (isAr()) {
                "تعذر النشر: يجب تسجيل الدخول بحساب الأدمن أولاً"
            } else {
                "Failed: Admin sign-in required"
            }
            return
        }
        scope.launch(Dispatchers.IO) {
            _isAdminBusy.value = true
            _adminActionMessage.value = null
            try {
                val res = socialRepo.publishBroadcast(draft, user.id, user.displayName)
                res.onSuccess { newDocId ->
                    deletedBroadcastIds.remove(newDocId)
                    refreshServerBroadcasts()
                    _adminActionMessage.value = if (isAr()) "تم نشر الإشعار للجميع بنجاح!" else "Broadcast published to all users!"
                    withContext(Dispatchers.Main) { onSuccess() }
                }.onFailure { err ->
                    val detail = err.localizedMessage?.takeIf { it.isNotBlank() }
                    _adminActionMessage.value = if (isAr()) {
                        if (detail != null) "تعذر نشر الإشعار: $detail" else "تعذر نشر الإشعار. يرجى التحقق من الصلاحيات أو الاتصال."
                    } else {
                        if (detail != null) "Failed to publish broadcast: $detail" else "Failed to publish broadcast."
                    }
                }
            } finally {
                _isAdminBusy.value = false
            }
        }
    }

    fun deleteAdminBroadcast(broadcastId: String) {
        if (!_isAdminUser.value) {
            _adminActionMessage.value = if (isAr()) "تعذر حذف الرسالة: صلاحية الأدمن غير مفعلة" else "Failed: Admin access required"
            return
        }
        scope.launch(Dispatchers.IO) {
            val res = socialRepo.deleteBroadcast(broadcastId)
            res.onSuccess {
                deletedBroadcastIds.add(broadcastId)
                _broadcasts.update { list -> list.filterNot { it.id == broadcastId } }
                recomputeUnreadCount()
                refreshServerBroadcasts()
                _adminActionMessage.value = if (isAr()) "تم حذف الرسالة للجميع" else "Broadcast deleted for all users"
            }.onFailure { err ->
                val detail = err.localizedMessage?.takeIf { it.isNotBlank() }
                _adminActionMessage.value = if (isAr()) {
                    if (detail != null) "تعذر حذف الرسالة: $detail" else "تعذر حذف الرسالة"
                } else {
                    if (detail != null) "Failed to delete broadcast: $detail" else "Failed to delete broadcast"
                }
            }
        }
    }

    fun publishAdminRelease(draft: AdminReleaseDraft, onSuccess: () -> Unit = {}) {
        val user = activeUser
        if (user == null || !_isAdminUser.value) {
            _adminActionMessage.value = if (isAr()) "تعذر حفظ التحديث: يجب تسجيل الدخول بحساب الأدمن" else "Failed: Admin sign-in required"
            return
        }
        scope.launch(Dispatchers.IO) {
            _isAdminBusy.value = true
            _adminActionMessage.value = null
            try {
                val normalizedRepo = AppUpdateManager.normalizeGitHubRepoSlug(draft.githubRepo)
                    .ifBlank { draft.githubRepo.trim() }
                val cleanDraft = draft.copy(
                    githubRepo = normalizedRepo,
                    storeUrl = "",
                    isActive = true
                )
                val res = socialRepo.publishReleaseConfig(cleanDraft, user.id)
                res.onSuccess {
                    if (normalizedRepo.isNotBlank()) {
                        inboxStore.saveGitHubRepo(normalizedRepo)
                        _updateState.update { it.copy(githubRepo = normalizedRepo) }
                    }
                    refreshServerReleaseConfig()
                    _adminActionMessage.value = if (isAr()) "تم نشر إعلان التحديث بنجاح" else "App update notice published"
                    withContext(Dispatchers.Main) { onSuccess() }
                }.onFailure { err ->
                    val detail = err.localizedMessage?.takeIf { it.isNotBlank() }
                    _adminActionMessage.value = if (isAr()) {
                        if (detail != null) "تعذر حفظ التحديث: $detail" else "تعذر حفظ التحديث"
                    } else {
                        if (detail != null) "Failed to save release: $detail" else "Failed to save release"
                    }
                }
            } finally {
                _isAdminBusy.value = false
            }
        }
    }

    fun deleteAdminReleaseConfig() {
        if (!_isAdminUser.value) {
            _adminActionMessage.value = if (isAr()) "تعذر حذف رسالة التحديث: صلاحية الأدمن غير مفعلة" else "Failed: Admin access required"
            return
        }
        scope.launch(Dispatchers.IO) {
            _adminActionMessage.value = null
            val res = socialRepo.deleteReleaseConfig()
            res.onSuccess {
                _firestoreRelease.value = null
                runCatching { androidx.core.app.NotificationManagerCompat.from(context).cancel(3001) }
                _updateState.update {
                    it.copy(
                        updateAvailable = null,
                        isDismissedForSession = false,
                        isDownloadingApk = false,
                        downloadProgress = 0f,
                        downloadedApkPath = null,
                        needsInstallPermission = false,
                        downloadError = null,
                        errorMessage = null
                    )
                }
                recomputeUnreadCount()
                _adminActionMessage.value = if (isAr()) {
                    "تم حذف رسالة التحديث للجميع بنجاح"
                } else {
                    "Update announcement deleted for all users"
                }
            }.onFailure { err ->
                val detail = err.localizedMessage?.takeIf { it.isNotBlank() }
                _adminActionMessage.value = if (isAr()) {
                    if (detail != null) "تعذر حذف رسالة التحديث: $detail" else "تعذر حذف رسالة التحديث"
                } else {
                    if (detail != null) "Failed to delete update notice: $detail" else "Failed to delete update notice"
                }
            }
        }
    }

    fun fetchLatestGitHubReleaseForAdmin(
        repoInput: String,
        onCompleted: (Result<AppReleaseInfo?>) -> Unit
    ) {
        val slug = AppUpdateManager.normalizeGitHubRepoSlug(repoInput)
        if (slug.isBlank()) {
            onCompleted(
                Result.failure(
                    IllegalArgumentException(
                        if (isAr()) "أدخل اسم مستودع GitHub بصيغة owner/repo"
                        else "Enter GitHub repo as owner/repo"
                    )
                )
            )
            return
        }
        scope.launch(Dispatchers.IO) {
            val res = AppUpdateManager.fetchGitHubLatestRelease(slug)
            res.onSuccess {
                inboxStore.saveGitHubRepo(slug)
                _updateState.update { st -> st.copy(githubRepo = slug) }
            }
            withContext(Dispatchers.Main) {
                onCompleted(res)
            }
        }
    }

    fun clearActiveUpdateAnnouncement() {
        val user = activeUser
        if (user == null || !_isAdminUser.value) {
            _adminActionMessage.value = if (isAr()) "تعذر حذف إعلان التحديث: صلاحية الأدمن غير مفعلة" else "Failed: Admin access required"
            return
        }
        scope.launch(Dispatchers.IO) {
            _isAdminBusy.value = true
            _adminActionMessage.value = null
            try {
                val (releaseRes, broadcastRes) = coroutineScope {
                    val delRelease = async { socialRepo.deleteReleaseConfig() }
                    val delBroadcasts = async { socialRepo.clearUpdatePriorityBroadcasts() }
                    delRelease.await() to delBroadcasts.await()
                }
                if (releaseRes.isSuccess) {
                    _firestoreRelease.value = null
                    runCatching { androidx.core.app.NotificationManagerCompat.from(context).cancel(3001) }
                    _updateState.update {
                        it.copy(
                            updateAvailable = null,
                            isDismissedForSession = false,
                            isDownloadingApk = false,
                            downloadProgress = 0f,
                            downloadedApkPath = null,
                            needsInstallPermission = false,
                            downloadError = null,
                            errorMessage = null
                        )
                    }
                    refreshServerBroadcasts()
                    recomputeUnreadCount()
                    val removedBc = broadcastRes.getOrDefault(0)
                    _adminActionMessage.value = if (isAr()) {
                        if (removedBc > 0) "تم حذف إعلان التحديث و $removedBc رسالة تحديث عند الجميع"
                        else "تم حذف وإخفاء إعلان التحديث عند الجميع بنجاح"
                    } else {
                        "Active update announcement deleted for all users"
                    }
                } else {
                    val detail = releaseRes.exceptionOrNull()?.localizedMessage?.takeIf { it.isNotBlank() }
                    _adminActionMessage.value = if (isAr()) {
                        if (detail != null) "تعذر حذف إعلان التحديث: $detail" else "تعذر حذف إعلان التحديث"
                    } else {
                        if (detail != null) "Failed to clear update alert: $detail" else "Failed to clear update alert"
                    }
                }
            } finally {
                _isAdminBusy.value = false
            }
        }
    }

    fun clearAdminMessage() {
        _adminActionMessage.value = null
    }

    // ==================== USER PROFILES & LIVE LISTENING STATS ====================

    fun syncPublicProfileStats(
        stats: ListeningStatsSnapshot,
        friendsCount: Int,
        followedArtists: List<FollowedArtistEntity>
    ) {
        val user = activeUser ?: return
        if (!user.isSignedIn || user.id.isBlank()) return

        val topTrack = stats.topTracks.firstOrNull()
        val topArtist = stats.topArtists.firstOrNull()
        val topTrackCover = topTrack?.coverUri?.takeIf { it.startsWith("http", true) }.orEmpty()
        val topArtistAvatar = topArtist?.sampleCoverUri?.takeIf { it.startsWith("http", true) }.orEmpty()
        val previews = followedArtists.take(15).map { entity ->
            PublicFollowedArtistPreview(
                name = entity.artistName,
                avatarUrl = entity.avatarUrl.takeIf { it.startsWith("http", true) }.orEmpty(),
                genre = entity.genre
            )
        }

        val sig = buildString {
            append(user.id).append('|')
            append(friendsCount).append('|')
            append(followedArtists.size).append('|')
            append(stats.totalListeningSeconds / 10L).append('|')
            append(stats.totalPlays).append('|')
            append(topTrack?.title.orEmpty()).append('|')
            append(topArtist?.displayName.orEmpty()).append('|')
            append(previews.joinToString(",") { it.name })
        }
        if (sig == lastStatsSyncSignature) return
        lastStatsSyncSignature = sig

        // Optimistically update local own-profile details if currently open
        if (_userProfileDetails.value?.isOwnProfile == true) {
            _userProfileDetails.update { details ->
                details?.copy(
                    profile = (details.profile ?: _friendsState.value.myDirectoryProfile)?.copy(
                        friendsCount = friendsCount,
                        followingArtistsCount = followedArtists.size,
                        totalListeningSeconds = stats.totalListeningSeconds,
                        totalPlays = stats.totalPlays,
                        topTrackTitle = topTrack?.title.orEmpty(),
                        topTrackArtist = topTrack?.artistDisplay.orEmpty(),
                        topTrackCoverUrl = topTrackCover.ifBlank { topTrack?.coverUri.orEmpty() },
                        topArtistName = topArtist?.displayName.orEmpty(),
                        topArtistNameAr = topArtist?.displayNameAr.orEmpty(),
                        topArtistAvatarUrl = topArtistAvatar.ifBlank { topArtist?.sampleCoverUri.orEmpty() },
                        followedArtistsPreview = previews
                    )
                )
            }
        }

        scope.launch(Dispatchers.IO) {
            socialRepo.updateUserStatsSummary(
                uid = user.id,
                friendsCount = friendsCount,
                followingArtistsCount = followedArtists.size,
                totalListeningSeconds = stats.totalListeningSeconds,
                totalPlays = stats.totalPlays,
                topTrackTitle = topTrack?.title.orEmpty(),
                topTrackArtist = topTrack?.artistDisplay.orEmpty(),
                topTrackCoverUrl = topTrackCover,
                topArtistName = topArtist?.displayName.orEmpty(),
                topArtistNameAr = topArtist?.displayNameAr.orEmpty(),
                topArtistAvatarUrl = topArtistAvatar,
                followedArtistsPreview = previews
            )
        }
    }

    fun openUserProfile(
        targetUid: String,
        localStats: ListeningStatsSnapshot,
        localFollowedArtists: List<FollowedArtistEntity>
    ) {
        val myUid = activeUser?.id.orEmpty()
        val resolvedTarget = targetUid.ifBlank { myUid }
        if (resolvedTarget.isBlank()) return
        val isOwn = resolvedTarget == myUid

        val cachedFriend = _friendsState.value.friends.firstOrNull { it.friendUid == resolvedTarget }?.profile
        val initialProfile = if (isOwn) {
            val base = _friendsState.value.myDirectoryProfile ?: PublicUserProfile(
                uid = myUid,
                displayName = activeUser?.displayName.orEmpty().ifBlank { "Tunify Listener" },
                handle = SocialAndBroadcastRepository.generateDefaultHandle(
                    activeUser?.displayName.orEmpty(),
                    activeUser?.email.orEmpty(),
                    myUid
                ),
                inviteCode = SocialAndBroadcastRepository.generateInviteCode(myUid),
                avatarUrl = activeUser?.avatarUri.orEmpty()
            )
            val topTrack = localStats.topTracks.firstOrNull()
            val topArtist = localStats.topArtists.firstOrNull()
            base.copy(
                avatarUrl = activeUser?.avatarUri?.takeIf { it.isNotBlank() } ?: base.avatarUrl,
                friendsCount = _friendsState.value.friends.size,
                followingArtistsCount = localFollowedArtists.size,
                totalListeningSeconds = localStats.totalListeningSeconds,
                totalPlays = localStats.totalPlays,
                topTrackTitle = topTrack?.title.orEmpty(),
                topTrackArtist = topTrack?.artistDisplay.orEmpty(),
                topTrackCoverUrl = topTrack?.coverUri.orEmpty(),
                topArtistName = topArtist?.displayName.orEmpty(),
                topArtistNameAr = topArtist?.displayNameAr.orEmpty(),
                topArtistAvatarUrl = topArtist?.sampleCoverUri.orEmpty(),
                followedArtistsPreview = localFollowedArtists.map {
                    PublicFollowedArtistPreview(it.artistName, it.avatarUrl, it.genre)
                }
            )
        } else {
            cachedFriend
        }

        _userProfileDetails.value = UserProfileDetailsState(
            targetUid = resolvedTarget,
            isOwnProfile = isOwn,
            profile = initialProfile,
            sharedPlaylists = if (isOwn) _sharedPlaylists.value else emptyList(),
            isLoading = !isOwn || initialProfile == null
        )

        scope.launch(Dispatchers.IO) {
            val fetchedProfile = if (isOwn) {
                initialProfile
            } else {
                socialRepo.fetchUserDirectoryProfile(resolvedTarget).getOrNull() ?: cachedFriend
            }
            val playlists = if (isOwn) {
                _sharedPlaylists.value
            } else {
                sharedPlaylistRepo.fetchPublicSharedPlaylistsForUser(resolvedTarget).getOrDefault(emptyList())
            }
            _userProfileDetails.update { current ->
                if (current?.targetUid != resolvedTarget) current
                else current.copy(
                    profile = fetchedProfile ?: current.profile,
                    sharedPlaylists = playlists,
                    isLoading = false
                )
            }
        }
    }

    fun closeUserProfile() {
        _userProfileDetails.value = null
    }

    fun saveOwnProfileEdits(
        displayName: String,
        rawHandle: String,
        avatarUri: String?,
        currentSong: Song?,
        isPlaying: Boolean,
        onCompleted: (Result<UserProfile>) -> Unit
    ) {
        val current = activeUser ?: return
        val cleanName = displayName.trim().ifBlank { current.displayName }
        val cleanHandle = SocialAndBroadcastRepository.normalizeHandle(rawHandle)
        if (cleanHandle.isNotBlank() && cleanHandle.length < 3) {
            scope.launch(Dispatchers.Main) {
                onCompleted(
                    Result.failure(
                        IllegalArgumentException(
                            if (isAr()) "المعرّف يجب أن يكون 3 أحرف إنجليزية أو أرقام على الأقل"
                            else "Handle must be at least 3 valid characters"
                        )
                    )
                )
            }
            return
        }
        val effectiveAvatar = avatarUri?.trim()?.takeIf { it.isNotBlank() } ?: current.avatarUri
        val updatedUser = current.copy(
            displayName = cleanName,
            avatarUri = effectiveAvatar
        )
        activeUser = updatedUser
        if (cleanHandle.length >= 3) {
            prefs.edit().putString("custom_handle_${current.id}", cleanHandle).apply()
        }

        _userProfileDetails.update { it?.copy(isSaving = true, errorMessage = null) }

        scope.launch(Dispatchers.IO) {
            val cloudAvatar = effectiveAvatar?.takeIf { it.startsWith("http", true) }
                ?: _friendsState.value.myDirectoryProfile?.avatarUrl.orEmpty()
            val res = socialRepo.syncUserDirectoryProfile(
                uid = current.id,
                displayName = cleanName,
                email = current.email,
                avatarUrl = cloudAvatar,
                preferredHandle = cleanHandle.takeIf { it.length >= 3 },
                shareListeningStatus = lastSharePref,
                nowPlayingTitle = currentSong?.title.orEmpty(),
                nowPlayingArtist = currentSong?.artist.orEmpty(),
                playingNow = isPlaying && currentSong != null
            )
            res.onSuccess { updatedDir ->
                _friendsState.update { it.copy(myDirectoryProfile = updatedDir) }
                _userProfileDetails.update { details ->
                    if (details?.isOwnProfile == true) {
                        details.copy(
                            isSaving = false,
                            profile = (details.profile ?: updatedDir).copy(
                                displayName = updatedDir.displayName,
                                handle = updatedDir.handle,
                                avatarUrl = effectiveAvatar.orEmpty().ifBlank { updatedDir.avatarUrl }
                            )
                        )
                    } else details
                }
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    onCompleted(Result.success(updatedUser))
                }
            }.onFailure { err ->
                _userProfileDetails.update { it?.copy(isSaving = false, errorMessage = err.localizedMessage) }
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    onCompleted(Result.failure(err))
                }
            }
        }
    }

    // ==================== COLLABORATIVE SHARED PLAYLISTS ====================

    fun openSharedPlaylist(playlistId: String) {
        if (playlistId.isBlank()) return
        val cached = _sharedPlaylists.value.firstOrNull { it.id == playlistId }
            ?: _userProfileDetails.value?.sharedPlaylists?.firstOrNull { it.id == playlistId }
        if (cached != null) {
            _activeSharedPlaylist.value = cached
        }
        activeSharedPlaylistJob?.cancel()
        activeSharedPlaylistJob = scope.launch {
            sharedPlaylistRepo.observeSharedPlaylist(playlistId)
                .catch { emitIfNotCanceled(it, null) }
                .collect { sp ->
                    if (sp != null) _activeSharedPlaylist.value = sp
                }
        }
    }

    fun closeSharedPlaylist() {
        activeSharedPlaylistJob?.cancel()
        activeSharedPlaylistJob = null
        _activeSharedPlaylist.value = null
    }

    fun promoteOrSharePlaylist(
        localPlaylist: Playlist,
        localSongs: List<Song>,
        onResult: (Result<SharedPlaylist>) -> Unit
    ) {
        val owner = myPublicIdentityOrNull()
        if (owner == null) {
            onResult(Result.failure(IllegalStateException("Sign in required")))
            return
        }
        scope.launch(Dispatchers.IO) {
            // Check if a collaborative copy with matching name & owner already exists
            val existing = _sharedPlaylists.value.firstOrNull {
                it.ownerUid == owner.uid && it.name.equals(localPlaylist.name.trim(), ignoreCase = true)
            }
            if (existing != null) {
                kotlinx.coroutines.withContext(Dispatchers.Main) { onResult(Result.success(existing)) }
                return@launch
            }

            val tracks = localSongs.map { song -> song.toSharedTrack(owner) }
            val cover = localPlaylist.coverUri?.takeIf { it.startsWith("http", true) }
                ?: localSongs.firstNotNullOfOrNull { (it.coverUri ?: it.artworkUrl)?.takeIf { url -> url.startsWith("http", true) } }
            val res = sharedPlaylistRepo.createSharedPlaylist(
                name = localPlaylist.name,
                description = localPlaylist.description,
                coverUri = cover,
                owner = owner,
                initialTracks = tracks
            )
            kotlinx.coroutines.withContext(Dispatchers.Main) { onResult(res) }
        }
    }

    fun createSharedPlaylist(
        name: String,
        description: String = "",
        initialTracks: List<Song> = emptyList(),
        onResult: (Result<SharedPlaylist>) -> Unit = {}
    ) {
        val owner = myPublicIdentityOrNull()
        if (owner == null) {
            onResult(Result.failure(IllegalStateException("Sign in required")))
            return
        }
        scope.launch(Dispatchers.IO) {
            val res = sharedPlaylistRepo.createSharedPlaylist(
                name = name,
                description = description,
                coverUri = initialTracks.firstNotNullOfOrNull { (it.coverUri ?: it.artworkUrl)?.takeIf { u -> u.startsWith("http", true) } },
                owner = owner,
                initialTracks = initialTracks.map { it.toSharedTrack(owner) }
            )
            kotlinx.coroutines.withContext(Dispatchers.Main) { onResult(res) }
        }
    }

    fun inviteFriendToSharedPlaylist(
        playlistId: String,
        friend: PublicUserProfile,
        onResult: (Result<Unit>) -> Unit
    ) {
        scope.launch(Dispatchers.IO) {
            val res = sharedPlaylistRepo.inviteFriendToPlaylist(playlistId, friend)
            kotlinx.coroutines.withContext(Dispatchers.Main) { onResult(res) }
        }
    }

    fun joinSharedPlaylistByCode(
        rawCode: String,
        onResult: (Result<SharedPlaylist>) -> Unit
    ) {
        val joiner = myPublicIdentityOrNull()
        if (joiner == null) {
            onResult(Result.failure(IllegalStateException("Sign in required")))
            return
        }
        scope.launch(Dispatchers.IO) {
            val res = sharedPlaylistRepo.joinSharedPlaylistByCode(rawCode, joiner)
            res.onSuccess { joined ->
                _activeSharedPlaylist.value = joined
            }
            kotlinx.coroutines.withContext(Dispatchers.Main) { onResult(res) }
        }
    }

    fun addSongToSharedPlaylist(
        playlistId: String,
        song: Song,
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        val adder = myPublicIdentityOrNull() ?: return
        scope.launch(Dispatchers.IO) {
            val res = sharedPlaylistRepo.addTrackToSharedPlaylist(
                playlistId = playlistId,
                track = song.toSharedTrack(adder)
            )
            kotlinx.coroutines.withContext(Dispatchers.Main) { onResult(res) }
        }
    }

    fun removeTrackFromSharedPlaylist(playlistId: String, trackId: String) {
        scope.launch(Dispatchers.IO) {
            sharedPlaylistRepo.removeTrackFromSharedPlaylist(playlistId, trackId)
        }
    }

    fun moveTrackInSharedPlaylist(playlistId: String, fromIndex: Int, toIndex: Int) {
        scope.launch(Dispatchers.IO) {
            sharedPlaylistRepo.reorderTrackInSharedPlaylist(playlistId, fromIndex, toIndex)
        }
    }

    fun deleteOrLeaveSharedPlaylist(playlistId: String, onDone: () -> Unit = {}) {
        val myUid = activeUser?.id ?: return
        scope.launch(Dispatchers.IO) {
            sharedPlaylistRepo.deleteOrLeaveSharedPlaylist(playlistId, myUid)
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                if (_activeSharedPlaylist.value?.id == playlistId) {
                    closeSharedPlaylist()
                }
                onDone()
            }
        }
    }

    private fun myPublicIdentityOrNull(): PublicUserProfile? {
        val user = activeUser ?: return null
        if (!user.isSignedIn || user.id.isBlank()) return null
        return _friendsState.value.myDirectoryProfile ?: PublicUserProfile(
            uid = user.id,
            displayName = user.displayName.ifBlank { "Tunify Listener" },
            handle = SocialAndBroadcastRepository.generateDefaultHandle(user.displayName, user.email, user.id),
            inviteCode = SocialAndBroadcastRepository.generateInviteCode(user.id),
            avatarUrl = user.avatarUri?.takeIf { it.startsWith("http", true) }.orEmpty()
        )
    }

    private fun Song.toSharedTrack(adder: PublicUserProfile): SharedPlaylistTrack {
        val cleanCover = (coverUri ?: artworkUrl)?.takeIf { it.startsWith("http", true) }.orEmpty()
        val cleanSource = sourceUrl?.takeIf { it.startsWith("http", true) }.orEmpty()
        val stableId = "trk_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        return SharedPlaylistTrack(
            trackId = stableId,
            title = title.trim().ifBlank { "Tunify Track" },
            artist = artist.trim().ifBlank { "Unknown Artist" },
            album = album.trim(),
            durationMs = maxOf(0L, durationMs),
            coverUri = cleanCover,
            sourceUrl = cleanSource,
            addedByUid = adder.uid,
            addedByName = adder.displayName.ifBlank { "Tunify" },
            addedByAvatar = adder.avatarUrl,
            addedAtMs = System.currentTimeMillis()
        )
    }

    companion object {
        private const val TAG = "SocialUpdateCoordinator"
    }
}
