package com.example.viewmodel

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.example.data.firebase.AdminReleaseDraft
import com.example.data.firebase.BroadcastDraft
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
import com.example.model.PublicUserProfile
import com.example.model.Song
import com.example.model.UserProfile
import com.example.service.NotificationInboxStore
import com.example.service.TunifyMessagingService
import com.example.service.TunifyNotificationHelper
import com.example.update.AppUpdateManager
import com.example.util.AppLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Coordinates real-time Firestore Friends social state, App Update checking (Firestore + GitHub Releases),
 * Global Broadcasts & In-App Notification Inbox, and Authorized Admin Console actions.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SocialAndUpdateCoordinator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val socialRepo: SocialAndBroadcastRepository,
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

    private var activeUser: UserProfile? = null
    private var socialObserversJob: Job? = null
    private var releaseAndBroadcastJob: Job? = null
    private var lastPlaybackSignature: String? = null
    private var lastSharePref: Boolean = true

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

        // Admin visibility check
        scope.launch(Dispatchers.IO) {
            val hasAdminDoc = socialRepo.checkIsAdminDoc(profile.id)
            _isAdminUser.value = TunifyAdminConfig.isAuthorizedAdmin(
                email = profile.email,
                hasAdminMarkerDoc = hasAdminDoc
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
        activeUser = null
        lastPlaybackSignature = null
        _isAdminUser.value = false
        _friendsState.value = FriendsState()
        _broadcasts.value = emptyList()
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

        socialObserversJob = scope.launch {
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
                        _broadcasts.value = list
                        _localPushAlerts.value = inboxStore.getLocalPushAlerts()
                        recomputeUnreadCount()

                        // Trigger outside Android system notification for newly arrived unread broadcasts
                        val latest = list.firstOrNull()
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
                                body = latest.body,
                                isImportant = latest.resolvedPriority().rawValue != "normal"
                            )
                        }
                    }
            }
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

        val merged = AppUpdateManager.mergeReleaseSources(
            firestoreRelease = firestoreRelease,
            githubRelease = githubRes.getOrNull()
        )

        val currentVer = BuildConfig.VERSION_NAME
        val currentCode = BuildConfig.VERSION_CODE
        val hasUpdate = merged != null && AppUpdateManager.isNewerVersion(
            currentVersion = currentVer,
            latestVersion = merged.latestVersion,
            currentCode = currentCode,
            latestCode = merged.latestVersionCode
        )

        val errMsg = if (manualCheck && merged == null && githubRes.isFailure) {
            if (isAr()) "تعذر الاتصال بمصدر التحديثات حالياً" else "Could not reach release server right now"
        } else {
            null
        }

        _updateState.update {
            it.copy(
                isChecking = false,
                updateAvailable = if (hasUpdate) merged else null,
                isDismissedForSession = if (manualCheck && hasUpdate) false else it.isDismissedForSession,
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
        val release = _updateState.value.updateAvailable ?: return
        _updateState.update { it.copy(isDownloadingApk = true) }
        val res = AppUpdateManager.downloadOrOpenUpdate(context, release, isAr())
        _updateState.update { it.copy(isDownloadingApk = false) }
        res.onSuccess { msg -> onFeedback(msg) }
            .onFailure { err -> onFeedback(err.localizedMessage ?: "Update unavailable") }
    }

    fun openStoreForUpdate() {
        val storeUrl = _updateState.value.updateAvailable?.storeUrl?.takeIf { it.isNotBlank() }
        AppUpdateManager.openPlayStoreListing(context, storeUrl)
    }

    // ==================== INBOX / NOTIFICATIONS ====================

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
        unread += _broadcasts.value.count { it.id.isNotBlank() && !read.contains(it.id) }
        unread += _localPushAlerts.value.count { !read.contains(it.id) }
        _unreadNotificationCount.value = unread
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
        val user = activeUser ?: return
        if (!_isAdminUser.value) return
        scope.launch(Dispatchers.IO) {
            _isAdminBusy.value = true
            _adminActionMessage.value = null
            val res = socialRepo.publishBroadcast(draft, user.id, user.displayName)
            _isAdminBusy.value = false
            res.onSuccess {
                _adminActionMessage.value = if (isAr()) "تم إرسال الرسالة الجماعية بنجاح" else "Broadcast published"
                kotlinx.coroutines.withContext(Dispatchers.Main) { onSuccess() }
            }.onFailure { err ->
                _adminActionMessage.value = err.localizedMessage
                    ?: if (isAr()) "تعذر إرسال الرسالة" else "Failed to publish broadcast"
            }
        }
    }

    fun deleteAdminBroadcast(broadcastId: String) {
        if (!_isAdminUser.value) return
        scope.launch(Dispatchers.IO) {
            socialRepo.deleteBroadcast(broadcastId)
        }
    }

    fun publishAdminRelease(draft: AdminReleaseDraft, onSuccess: () -> Unit = {}) {
        val user = activeUser ?: return
        if (!_isAdminUser.value) return
        scope.launch(Dispatchers.IO) {
            _isAdminBusy.value = true
            _adminActionMessage.value = null
            val res = socialRepo.publishReleaseConfig(draft, user.id)
            _isAdminBusy.value = false
            res.onSuccess {
                _adminActionMessage.value = if (isAr()) "تم حفظ ونشر بيانات التحديث" else "Release manifest saved"
                kotlinx.coroutines.withContext(Dispatchers.Main) { onSuccess() }
            }.onFailure { err ->
                _adminActionMessage.value = err.localizedMessage
                    ?: if (isAr()) "تعذر حفظ التحديث" else "Failed to save release"
            }
        }
    }

    fun clearAdminMessage() {
        _adminActionMessage.value = null
    }

    companion object {
        private const val TAG = "SocialUpdateCoordinator"
    }
}
