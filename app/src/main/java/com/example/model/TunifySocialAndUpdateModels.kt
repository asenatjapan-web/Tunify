package com.example.model

import androidx.annotation.Keep
import com.example.BuildConfig
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class ReleaseSource {
    FIRESTORE,
    GITHUB,
    COMBINED
}

data class AppReleaseInfo(
    val latestVersion: String = "",
    val latestVersionCode: Int = 0,
    val changelogAr: String = "",
    val changelogEn: String = "",
    val apkDownloadUrl: String = "",
    val storeUrl: String = "",
    val githubRepo: String = "",
    val forceUpdate: Boolean = false,
    val source: ReleaseSource = ReleaseSource.FIRESTORE,
    val publishedAtMs: Long = 0L
)

data class AppUpdateCheckState(
    val currentVersion: String = BuildConfig.VERSION_NAME,
    val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    val isChecking: Boolean = false,
    val updateAvailable: AppReleaseInfo? = null,
    val isDismissedForSession: Boolean = false,
    val isDownloadingApk: Boolean = false,
    val errorMessage: String? = null,
    val lastCheckedAtMs: Long = 0L,
    val githubRepo: String = ""
)

enum class BroadcastPriority(val rawValue: String) {
    NORMAL("normal"),
    IMPORTANT("important"),
    UPDATE("update");

    companion object {
        fun fromRaw(raw: String?): BroadcastPriority {
            return entries.firstOrNull { it.rawValue.equals(raw?.trim(), ignoreCase = true) } ?: NORMAL
        }
    }
}

@Keep
@IgnoreExtraProperties
data class BroadcastNotification(
    @DocumentId val id: String = "",
    val title: String = "",
    val body: String = "",
    val priority: String = "normal",
    val actionUrl: String = "",
    val versionTag: String = "",
    val authorUid: String = "",
    val authorName: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun resolvedPriority(): BroadcastPriority = BroadcastPriority.fromRaw(priority)
}

data class LocalPushAlert(
    val id: String,
    val title: String,
    val body: String,
    val priority: String = "normal",
    val actionUrl: String = "",
    val versionTag: String = "",
    val receivedAtMs: Long = System.currentTimeMillis()
)

@Keep
@IgnoreExtraProperties
data class PublicUserProfile(
    val uid: String = "",
    val displayName: String = "",
    val handle: String = "",
    val inviteCode: String = "",
    val avatarUrl: String = "",
    val shareListeningStatus: Boolean = true,
    val nowPlayingTitle: String = "",
    val nowPlayingArtist: String = "",
    val playingNow: Boolean = false,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FriendRequestModel(
    @DocumentId val id: String = "",
    val fromUid: String = "",
    val toUid: String = "",
    val fromName: String = "",
    val fromHandle: String = "",
    val fromAvatar: String = "",
    val toName: String = "",
    val toHandle: String = "",
    val toAvatar: String = "",
    val status: String = "pending",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FriendshipModel(
    @DocumentId val id: String = "",
    val memberUids: List<String> = emptyList(),
    val createdByUid: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun friendUidFor(myUid: String): String {
        return memberUids.firstOrNull { it != myUid } ?: ""
    }
}

data class FriendUiItem(
    val friendUid: String,
    val profile: PublicUserProfile,
    val friendshipId: String
)

data class FriendsState(
    val myDirectoryProfile: PublicUserProfile? = null,
    val friends: List<FriendUiItem> = emptyList(),
    val incomingRequests: List<FriendRequestModel> = emptyList(),
    val outgoingRequests: List<FriendRequestModel> = emptyList(),
    val searchQuery: String = "",
    val searchResults: List<PublicUserProfile> = emptyList(),
    val isSearching: Boolean = false,
    val isLoading: Boolean = false,
    val isActionBusy: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)
