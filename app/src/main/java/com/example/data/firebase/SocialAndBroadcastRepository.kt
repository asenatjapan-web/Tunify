package com.example.data.firebase

import android.content.Context
import android.util.Log
import com.example.R
import com.example.model.AppReleaseInfo
import com.example.model.BroadcastNotification
import com.example.model.FriendRequestModel
import com.example.model.FriendshipModel
import com.example.model.PublicFollowedArtistPreview
import com.example.model.PublicUserProfile
import com.example.model.ReleaseSource
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

object TunifyAdminConfig {
    val ADMIN_EMAILS: Set<String> = setOf("malekgamingyhflow123456789@gmail.com")
    val ADMIN_UIDS: Set<String> = emptySet()

    fun isAuthorizedAdmin(
        email: String?,
        uid: String? = null,
        hasAdminMarkerDoc: Boolean = false,
        userRole: String? = null
    ): Boolean {
        if (hasAdminMarkerDoc) return true
        if (userRole?.trim()?.equals("admin", ignoreCase = true) == true) return true
        val normalizedUid = uid?.trim().orEmpty()
        if (normalizedUid.isNotBlank() && normalizedUid in ADMIN_UIDS) return true
        val normalizedEmail = email?.trim()?.lowercase().orEmpty()
        return normalizedEmail.isNotBlank() && normalizedEmail in ADMIN_EMAILS
    }
}

data class BroadcastDraft(
    val title: String,
    val body: String,
    val priority: String = "normal",
    val actionUrl: String = "",
    val versionTag: String = ""
)

data class AdminReleaseDraft(
    val latestVersion: String,
    val latestVersionCode: Int,
    val changelogAr: String,
    val changelogEn: String,
    val apkDownloadUrl: String,
    val storeUrl: String,
    val githubRepo: String,
    val isActive: Boolean = true,
    val forceUpdate: Boolean
)

/**
 * Manages Friends discovery/live-listening status, Global Broadcasts, and App Release Config
 * in Firestore using the provisioned named database ID (`R.string.firestore_database_id`).
 */
class SocialAndBroadcastRepository(
    private val db: FirebaseFirestore?,
    private val auth: FirebaseAuth?,
    private val appContext: Context? = null
) {
    constructor(context: Context) : this(
        db = try {
            val dbId = context.applicationContext.getString(R.string.firestore_database_id)
            if (dbId.isNotBlank()) FirebaseFirestore.getInstance(dbId) else null
        } catch (e: Exception) {
            Log.w(TAG, "Firestore unavailable: ${e.message}")
            null
        },
        auth = try {
            FirebaseAuth.getInstance()
        } catch (_: Exception) {
            null
        },
        appContext = context.applicationContext
    )

    private val restClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    companion object {
        private const val TAG = "SocialBroadcastRepo"
        private const val DIR_COLLECTION = "user_directory"
        private const val REQUESTS_COLLECTION = "friend_requests"
        private const val FRIENDSHIPS_COLLECTION = "friendships"
        private const val APP_CONFIG_COLLECTION = "app_config"
        private const val RELEASE_DOC_ID = "release"
        private const val BROADCASTS_COLLECTION = "broadcasts"
        private const val ADMINS_COLLECTION = "admins"
        private const val USERS_COLLECTION = "users"

        fun generateDefaultHandle(displayName: String, email: String, uid: String): String {
            val baseFromEmail = email.substringBefore("@").trim().lowercase()
            val baseFromName = displayName.trim().lowercase()
            val candidateRaw = if (baseFromEmail.any { it in 'a'..'z' || it in '0'..'9' }) {
                baseFromEmail
            } else {
                baseFromName
            }
            val sanitized = candidateRaw
                .replace(Regex("[^a-z0-9_.]"), "")
                .take(20)
            val suffix = uid.filter { it.isLetterOrDigit() }.lowercase().take(4).ifBlank { "101" }
            val combined = if (sanitized.length >= 3) {
                "${sanitized}_$suffix"
            } else {
                "tunify_$suffix"
            }
            return combined.take(32)
        }

        fun normalizeHandle(raw: String): String {
            return raw.trim()
                .removePrefix("@")
                .lowercase()
                .replace(Regex("[^a-z0-9_.]"), "")
                .take(32)
        }

        fun generateInviteCode(uid: String): String {
            val codeBody = uid.filter { it.isLetterOrDigit() }
                .uppercase()
                .take(6)
                .padEnd(6, 'X')
            return "TUN-$codeBody"
        }

        fun canonicalFriendshipId(uidA: String, uidB: String): String {
            return if (uidA <= uidB) "${uidA}_${uidB}" else "${uidB}_${uidA}"
        }

        fun maskEmail(email: String): String {
            val clean = email.trim().lowercase()
            if (!clean.contains("@")) return ""
            val local = clean.substringBefore("@").trim()
            val domain = clean.substringAfter("@").trim()
            if (local.isBlank() || domain.isBlank()) return ""
            val visible = local.take(if (local.length >= 3) 2 else 1)
            return "$visible***@$domain".take(120)
        }
    }

    private fun currentVerifiedUid(): String? {
        return try {
            auth?.currentUser?.uid?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun checkIsAdminDoc(uid: String): Boolean {
        val fs = db ?: return false
        val signedUid = currentVerifiedUid() ?: return false
        if (uid != signedUid) return false
        return try {
            val adminMarkerSnap = runCatching {
                fs.collection(ADMINS_COLLECTION).document(uid).get().await()
            }.getOrNull()
            if (adminMarkerSnap?.exists() == true) return true

            val userSnap = runCatching {
                fs.collection(USERS_COLLECTION).document(uid).get().await()
            }.getOrNull()
            val role = userSnap?.getString("role")?.trim()
            role.equals("admin", ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    suspend fun syncUserDirectoryProfile(
        uid: String,
        displayName: String,
        email: String,
        avatarUrl: String?,
        preferredHandle: String? = null,
        shareListeningStatus: Boolean = true,
        nowPlayingTitle: String = "",
        nowPlayingArtist: String = "",
        playingNow: Boolean = false
    ): Result<PublicUserProfile> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("User not signed in"))
        if (uid != signedUid) {
            return Result.failure(IllegalStateException("Cross-user write rejected"))
        }

        val path = "$DIR_COLLECTION/$uid"
        return try {
            val docRef = fs.collection(DIR_COLLECTION).document(uid)
            val existing = runCatching { docRef.get().await() }.getOrNull()
            val existingHandle = existing?.getString("handle")?.takeIf { it.length >= 3 }
            val existingInvite = existing?.getString("inviteCode")?.takeIf { it.length >= 6 }

            val cleanHandle = preferredHandle
                ?.let { normalizeHandle(it) }
                ?.takeIf { it.length >= 3 }
                ?: existingHandle
                ?: generateDefaultHandle(displayName, email, uid)
            val cleanInvite = existingInvite ?: generateInviteCode(uid)
            val cleanName = displayName.trim().ifBlank { "Tunify Listener" }.take(80)
            val cleanAvatar = avatarUrl?.trim()?.take(600).orEmpty()
            val maskedEmail = maskEmail(email)

            val payload = hashMapOf<String, Any>(
                "uid" to uid,
                "displayName" to cleanName,
                "handle" to cleanHandle,
                "inviteCode" to cleanInvite,
                "avatarUrl" to cleanAvatar,
                "shareListeningStatus" to shareListeningStatus,
                "nowPlayingTitle" to if (shareListeningStatus) nowPlayingTitle.trim().take(200) else "",
                "nowPlayingArtist" to if (shareListeningStatus) nowPlayingArtist.trim().take(160) else "",
                "playingNow" to (shareListeningStatus && playingNow),
                "lastActive" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (maskedEmail.isNotBlank()) {
                payload["emailMasked"] = maskedEmail
            }
            docRef.set(payload, SetOptions.merge()).await()
            Result.success(
                PublicUserProfile(
                    uid = uid,
                    displayName = cleanName,
                    handle = cleanHandle,
                    inviteCode = cleanInvite,
                    avatarUrl = cleanAvatar,
                    shareListeningStatus = shareListeningStatus,
                    nowPlayingTitle = if (shareListeningStatus) nowPlayingTitle else "",
                    nowPlayingArtist = if (shareListeningStatus) nowPlayingArtist else "",
                    playingNow = shareListeningStatus && playingNow,
                    emailMasked = maskedEmail
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateLiveListeningStatus(
        uid: String,
        shareListeningStatus: Boolean,
        nowPlayingTitle: String,
        nowPlayingArtist: String,
        playingNow: Boolean
    ): Result<Unit> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("User not signed in"))
        if (uid != signedUid) return Result.failure(IllegalStateException("Cross-user write rejected"))

        val path = "$DIR_COLLECTION/$uid"
        return try {
            val updates = mapOf(
                "shareListeningStatus" to shareListeningStatus,
                "nowPlayingTitle" to if (shareListeningStatus) nowPlayingTitle.trim().take(200) else "",
                "nowPlayingArtist" to if (shareListeningStatus) nowPlayingArtist.trim().take(160) else "",
                "playingNow" to (shareListeningStatus && playingNow),
                "lastActive" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            fs.collection(DIR_COLLECTION).document(uid).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun fetchUserDirectoryProfile(uid: String): Result<PublicUserProfile?> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        if (uid.isBlank() || currentVerifiedUid() == null) {
            return Result.failure(IllegalStateException("Sign in required"))
        }
        val path = "$DIR_COLLECTION/$uid"
        return try {
            val snap = fs.collection(DIR_COLLECTION).document(uid).get().await()
            Result.success(snap.toPublicUserProfile())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    suspend fun updateUserStatsSummary(
        uid: String,
        friendsCount: Int,
        followingArtistsCount: Int,
        totalListeningSeconds: Long,
        totalPlays: Int,
        topTrackTitle: String,
        topTrackArtist: String,
        topTrackCoverUrl: String,
        topArtistName: String,
        topArtistNameAr: String,
        topArtistAvatarUrl: String,
        followedArtistsPreview: List<PublicFollowedArtistPreview>
    ): Result<Unit> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("User not signed in"))
        if (uid != signedUid) return Result.failure(IllegalStateException("Cross-user write rejected"))

        val path = "$DIR_COLLECTION/$uid"
        return try {
            val previewList = followedArtistsPreview.take(15).map { item ->
                mapOf(
                    "name" to item.name.trim().take(120),
                    "avatarUrl" to item.avatarUrl.trim().take(600),
                    "genre" to item.genre.trim().take(80)
                )
            }
            val updates = mapOf(
                "friendsCount" to maxOf(0, friendsCount),
                "followingArtistsCount" to maxOf(0, followingArtistsCount),
                "totalListeningSeconds" to maxOf(0L, totalListeningSeconds),
                "totalPlays" to maxOf(0, totalPlays),
                "topTrackTitle" to topTrackTitle.trim().take(200),
                "topTrackArtist" to topTrackArtist.trim().take(160),
                "topTrackCoverUrl" to topTrackCoverUrl.trim().take(600),
                "topArtistName" to topArtistName.trim().take(120),
                "topArtistNameAr" to topArtistNameAr.trim().take(120),
                "topArtistAvatarUrl" to topArtistAvatarUrl.trim().take(600),
                "followedArtistsPreview" to previewList,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            fs.collection(DIR_COLLECTION).document(uid).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun searchUsersByQuery(query: String, myUid: String): Result<List<PublicUserProfile>> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        if (currentVerifiedUid() == null) {
            return Result.failure(IllegalStateException("Sign in required"))
        }
        val cleanRaw = query.trim()
        if (cleanRaw.length < 2) return Result.success(emptyList())

        val results = linkedMapOf<String, PublicUserProfile>()
        val cleanHandle = normalizeHandle(cleanRaw)
        val cleanUpperCode = cleanRaw.uppercase().replace(" ", "")

        return try {
            // 1. Invite code match (e.g. TUN-ABCDEF)
            if (cleanUpperCode.startsWith("TUN-") || cleanUpperCode.length in 6..24) {
                val codeSnap = fs.collection(DIR_COLLECTION)
                    .whereEqualTo("inviteCode", cleanUpperCode)
                    .limit(10)
                    .get()
                    .await()
                codeSnap.documents.forEach { doc ->
                    doc.toPublicUserProfile()?.let { if (it.uid != myUid) results[it.uid] = it }
                }
            }

            // 2. Handle exact + prefix match
            if (cleanHandle.length >= 2) {
                val handleSnap = fs.collection(DIR_COLLECTION)
                    .whereGreaterThanOrEqualTo("handle", cleanHandle)
                    .whereLessThanOrEqualTo("handle", "$cleanHandle\uf8ff")
                    .limit(12)
                    .get()
                    .await()
                handleSnap.documents.forEach { doc ->
                    doc.toPublicUserProfile()?.let { if (it.uid != myUid) results[it.uid] = it }
                }
            }

            // 3. Direct UID lookup when user pastes a valid ID
            if (cleanRaw.matches(Regex("^[a-zA-Z0-9_\\-]{8,128}$")) && cleanRaw != myUid) {
                val directDoc = runCatching {
                    fs.collection(DIR_COLLECTION).document(cleanRaw).get().await()
                }.getOrNull()
                directDoc?.toPublicUserProfile()?.let { if (it.uid != myUid) results[it.uid] = it }
            }

            Result.success(results.values.toList())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, DIR_COLLECTION)
            Result.failure(e)
        }
    }

    suspend fun sendFriendRequest(
        fromUser: PublicUserProfile,
        toUser: PublicUserProfile
    ): Result<Unit> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("User not signed in"))
        if (fromUser.uid != signedUid || toUser.uid.isBlank() || toUser.uid == signedUid) {
            return Result.failure(IllegalArgumentException("Invalid friend request target"))
        }

        val requestId = "${fromUser.uid}_${toUser.uid}"
        val path = "$REQUESTS_COLLECTION/$requestId"
        return try {
            val data = mapOf(
                "fromUid" to fromUser.uid,
                "toUid" to toUser.uid,
                "fromName" to fromUser.displayName.ifBlank { "Tunify" }.take(80),
                "fromHandle" to fromUser.handle.take(40),
                "fromAvatar" to fromUser.avatarUrl.take(600),
                "toName" to toUser.displayName.ifBlank { "Tunify" }.take(80),
                "toHandle" to toUser.handle.take(40),
                "toAvatar" to toUser.avatarUrl.take(600),
                "status" to "pending",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            fs.collection(REQUESTS_COLLECTION).document(requestId).set(data).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun acceptFriendRequest(request: FriendRequestModel): Result<Unit> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("User not signed in"))
        if (request.toUid != signedUid || request.fromUid.isBlank()) {
            return Result.failure(IllegalArgumentException("Only recipient can accept request"))
        }

        val reqDocId = request.id.ifBlank { "${request.fromUid}_${request.toUid}" }
        val friendshipId = canonicalFriendshipId(request.fromUid, request.toUid)
        val sortedMembers = listOf(request.fromUid, request.toUid).sorted()

        return try {
            val batch = fs.batch()
            val reqRef = fs.collection(REQUESTS_COLLECTION).document(reqDocId)
            batch.update(
                reqRef,
                mapOf(
                    "status" to "accepted",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            val friendshipRef = fs.collection(FRIENDSHIPS_COLLECTION).document(friendshipId)
            batch.set(
                friendshipRef,
                mapOf(
                    "memberUids" to sortedMembers,
                    "createdByUid" to signedUid,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "$FRIENDSHIPS_COLLECTION/$friendshipId")
            Result.failure(e)
        }
    }

    suspend fun declineOrCancelFriendRequest(requestId: String): Result<Unit> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        if (currentVerifiedUid() == null || requestId.isBlank()) {
            return Result.failure(IllegalStateException("Invalid request"))
        }
        val path = "$REQUESTS_COLLECTION/$requestId"
        return try {
            fs.collection(REQUESTS_COLLECTION).document(requestId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun addFriendDirectly(myUid: String, friendUid: String): Result<Unit> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("User not signed in"))
        if (myUid != signedUid || friendUid.isBlank() || friendUid == myUid) {
            return Result.failure(IllegalArgumentException("Invalid friend target"))
        }
        val friendshipId = canonicalFriendshipId(myUid, friendUid)
        val sortedMembers = listOf(myUid, friendUid).sorted()
        val path = "$FRIENDSHIPS_COLLECTION/$friendshipId"
        return try {
            val docRef = fs.collection(FRIENDSHIPS_COLLECTION).document(friendshipId)
            val alreadyExists = runCatching { docRef.get().await().exists() }.getOrDefault(false)
            if (!alreadyExists) {
                docRef.set(
                    mapOf(
                        "memberUids" to sortedMembers,
                        "createdByUid" to signedUid,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            // Clean up any stale pending requests between the pair if permitted
            runCatching { fs.collection(REQUESTS_COLLECTION).document("${myUid}_${friendUid}").delete().await() }
            runCatching { fs.collection(REQUESTS_COLLECTION).document("${friendUid}_${myUid}").delete().await() }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun removeFriend(myUid: String, friendUid: String): Result<Unit> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("User not signed in"))
        if (myUid != signedUid || friendUid.isBlank()) {
            return Result.failure(IllegalArgumentException("Invalid friendship"))
        }
        val friendshipId = canonicalFriendshipId(myUid, friendUid)
        val path = "$FRIENDSHIPS_COLLECTION/$friendshipId"
        return try {
            fs.collection(FRIENDSHIPS_COLLECTION).document(friendshipId).delete().await()
            // Clean up any historical request documents cleanly if permitted
            runCatching { fs.collection(REQUESTS_COLLECTION).document("${myUid}_${friendUid}").delete().await() }
            runCatching { fs.collection(REQUESTS_COLLECTION).document("${friendUid}_${myUid}").delete().await() }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    fun observeMyDirectoryProfile(uid: String): Flow<PublicUserProfile?> {
        val fs = db ?: return flowOf(null)
        if (uid.isBlank() || currentVerifiedUid() != uid) return flowOf(null)
        return callbackFlow {
            val listener = fs.collection(DIR_COLLECTION).document(uid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        handleFirestoreError(error, OperationType.GET, "$DIR_COLLECTION/$uid")
                        return@addSnapshotListener
                    }
                    trySend(snapshot?.toPublicUserProfile())
                }
            awaitClose { listener.remove() }
        }
    }

    fun observeIncomingFriendRequests(uid: String): Flow<List<FriendRequestModel>> {
        val fs = db ?: return flowOf(emptyList())
        if (uid.isBlank() || currentVerifiedUid() != uid) return flowOf(emptyList())
        return callbackFlow {
            val listener = fs.collection(REQUESTS_COLLECTION)
                .whereEqualTo("toUid", uid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        handleFirestoreError(error, OperationType.LIST, REQUESTS_COLLECTION)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents
                        ?.mapNotNull { doc ->
                            runCatching {
                                doc.toObject(
                                    FriendRequestModel::class.java,
                                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                                )
                            }.getOrNull()
                        }
                        ?.filter { it.status == "pending" }
                        ?.sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                        ?: emptyList()
                    trySend(list)
                }
            awaitClose { listener.remove() }
        }
    }

    fun observeOutgoingFriendRequests(uid: String): Flow<List<FriendRequestModel>> {
        val fs = db ?: return flowOf(emptyList())
        if (uid.isBlank() || currentVerifiedUid() != uid) return flowOf(emptyList())
        return callbackFlow {
            val listener = fs.collection(REQUESTS_COLLECTION)
                .whereEqualTo("fromUid", uid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        handleFirestoreError(error, OperationType.LIST, REQUESTS_COLLECTION)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents
                        ?.mapNotNull { doc ->
                            runCatching {
                                doc.toObject(
                                    FriendRequestModel::class.java,
                                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                                )
                            }.getOrNull()
                        }
                        ?.filter { it.status == "pending" }
                        ?.sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                        ?: emptyList()
                    trySend(list)
                }
            awaitClose { listener.remove() }
        }
    }

    fun observeFriendships(uid: String): Flow<List<FriendshipModel>> {
        val fs = db ?: return flowOf(emptyList())
        if (uid.isBlank() || currentVerifiedUid() != uid) return flowOf(emptyList())
        return callbackFlow {
            val listener = fs.collection(FRIENDSHIPS_COLLECTION)
                .whereArrayContains("memberUids", uid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        handleFirestoreError(error, OperationType.LIST, FRIENDSHIPS_COLLECTION)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents
                        ?.mapNotNull { doc ->
                            runCatching {
                                doc.toObject(
                                    FriendshipModel::class.java,
                                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                                )
                            }.getOrNull()
                        }
                        ?: emptyList()
                    trySend(list)
                }
            awaitClose { listener.remove() }
        }
    }

    fun observeDirectoryUsersByIds(uids: List<String>): Flow<Map<String, PublicUserProfile>> {
        val fs = db ?: return flowOf(emptyMap())
        val uniqueIds = uids.filter { it.isNotBlank() }.distinct().take(50)
        if (uniqueIds.isEmpty() || currentVerifiedUid() == null) return flowOf(emptyMap())

        val singleFlows = uniqueIds.map { targetUid ->
            callbackFlow<PublicUserProfile?> {
                val listener = fs.collection(DIR_COLLECTION).document(targetUid)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            handleFirestoreError(error, OperationType.GET, "$DIR_COLLECTION/$targetUid")
                            trySend(null)
                            return@addSnapshotListener
                        }
                        trySend(snapshot?.toPublicUserProfile())
                    }
                awaitClose { listener.remove() }
            }.catch { err ->
                val fsErr = generateSequence(err) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && err is CancellationException) throw err
                emit(null)
            }
        }

        return combine(singleFlows) { array ->
            array.filterNotNull().associateBy { it.uid }
        }
    }

    fun observeCommunityUsers(myUid: String): Flow<List<PublicUserProfile>> {
        val fs = db ?: return flowOf(emptyList())
        if (myUid.isBlank() || currentVerifiedUid() != myUid) return flowOf(emptyList())
        return callbackFlow {
            val listener = fs.collection(DIR_COLLECTION)
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .limit(50)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        handleFirestoreError(error, OperationType.LIST, DIR_COLLECTION)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents
                        ?.mapNotNull { doc -> doc.toPublicUserProfile() }
                        ?.filter { it.uid.isNotBlank() && it.uid != myUid }
                        ?.sortedWith(
                            compareByDescending<PublicUserProfile> { it.shareListeningStatus && it.playingNow }
                                .thenByDescending { (it.lastActive ?: it.updatedAt)?.toDate()?.time ?: 0L }
                        )
                        ?: emptyList()
                    trySend(list)
                }
            awaitClose { listener.remove() }
        }
    }

    fun observeReleaseConfig(): Flow<AppReleaseInfo?> {
        val fs = db ?: return flowOf(null)
        if (currentVerifiedUid() == null) return flowOf(null)
        return callbackFlow {
            val listener = fs.collection(APP_CONFIG_COLLECTION).document(RELEASE_DOC_ID)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        handleFirestoreError(error, OperationType.GET, "$APP_CONFIG_COLLECTION/$RELEASE_DOC_ID")
                        return@addSnapshotListener
                    }
                    if (snapshot == null || !snapshot.exists()) {
                        trySend(null)
                        return@addSnapshotListener
                    }
                    val ver = snapshot.getString("latestVersion")?.trim().orEmpty()
                    val active = snapshot.getBoolean("isActive") ?: true
                    if (ver.isBlank()) {
                        trySend(null)
                        return@addSnapshotListener
                    }
                    trySend(
                        AppReleaseInfo(
                            latestVersion = ver,
                            latestVersionCode = (snapshot.getLong("latestVersionCode") ?: 1L).toInt(),
                            changelogAr = snapshot.getString("changelogAr").orEmpty(),
                            changelogEn = snapshot.getString("changelogEn").orEmpty(),
                            apkDownloadUrl = snapshot.getString("apkDownloadUrl").orEmpty(),
                            storeUrl = snapshot.getString("storeUrl").orEmpty(),
                            githubRepo = snapshot.getString("githubRepo").orEmpty(),
                            isActive = active,
                            forceUpdate = if (active) (snapshot.getBoolean("forceUpdate") ?: false) else false,
                            source = ReleaseSource.FIRESTORE,
                            publishedAtMs = snapshot.getTimestamp(
                                "updatedAt",
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                            )?.toDate()?.time ?: System.currentTimeMillis()
                        )
                    )
                }
            awaitClose { listener.remove() }
        }
    }

    fun observeBroadcasts(): Flow<List<BroadcastNotification>> {
        val fs = db ?: return flowOf(emptyList())
        if (currentVerifiedUid() == null) return flowOf(emptyList())
        return callbackFlow {
            val listener = fs.collection(BROADCASTS_COLLECTION)
                .limit(50)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        handleFirestoreError(error, OperationType.LIST, BROADCASTS_COLLECTION)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents
                        ?.mapNotNull { doc ->
                            runCatching { doc.toBroadcastNotification() }.getOrNull()
                        }
                        ?.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                        ?: emptyList()
                    trySend(list)
                }
            awaitClose { listener.remove() }
        }
    }

    suspend fun publishBroadcast(
        draft: BroadcastDraft,
        authorUid: String,
        authorName: String
    ): Result<String> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("Sign in required"))
        if (authorUid != signedUid) {
            return Result.failure(IllegalStateException("Invalid author UID"))
        }

        val cleanTitle = draft.title.trim().take(140)
        val cleanBody = draft.body.trim().take(1200)
        if (cleanTitle.isBlank() || cleanBody.isBlank()) {
            return Result.failure(IllegalArgumentException("Title and message are required"))
        }

        val cleanPriority = draft.priority.lowercase().let {
            if (it in listOf("normal", "important", "update")) it else "normal"
        }
        val cleanActionUrl = draft.actionUrl.trim().take(600)
        val cleanVersionTag = draft.versionTag.trim().take(40)
        val cleanAuthorName = authorName.trim().ifBlank { "Tunify Admin" }.take(80)

        val docId = "bc_${System.currentTimeMillis()}_${UUID.randomUUID().toString().replace("-", "").take(6)}"
        val path = "$BROADCASTS_COLLECTION/$docId"
        return try {
            val payload = hashMapOf<String, Any>(
                "title" to cleanTitle,
                "message" to cleanBody,
                "body" to cleanBody,
                "active" to true,
                "priority" to cleanPriority,
                "actionUrl" to cleanActionUrl,
                "versionTag" to cleanVersionTag,
                "authorUid" to authorUid,
                "authorName" to cleanAuthorName,
                "createdAt" to FieldValue.serverTimestamp()
            )
            withTimeout(4_500L) {
                fs.collection(BROADCASTS_COLLECTION).document(docId).set(payload).await()
            }
            Result.success(docId)
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "SDK publishBroadcast timed out, trying REST API fallback: $path")
            publishBroadcastViaRest(
                docId = docId,
                title = cleanTitle,
                body = cleanBody,
                priority = cleanPriority,
                actionUrl = cleanActionUrl,
                versionTag = cleanVersionTag,
                authorUid = authorUid,
                authorName = cleanAuthorName
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isTransientFirestoreNetworkError(e)) {
                val restRes = publishBroadcastViaRest(
                    docId = docId,
                    title = cleanTitle,
                    body = cleanBody,
                    priority = cleanPriority,
                    actionUrl = cleanActionUrl,
                    versionTag = cleanVersionTag,
                    authorUid = authorUid,
                    authorName = cleanAuthorName
                )
                if (restRes.isSuccess) return restRes
            }
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteBroadcast(broadcastId: String): Result<Unit> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        if (currentVerifiedUid() == null || broadcastId.isBlank()) {
            return Result.failure(IllegalStateException("Invalid broadcast"))
        }
        val path = "$BROADCASTS_COLLECTION/$broadcastId"
        return try {
            withTimeout(4_500L) {
                fs.collection(BROADCASTS_COLLECTION).document(broadcastId).delete().await()
            }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "SDK deleteBroadcast timed out, trying REST API fallback: $path")
            deleteDocumentViaRest(path)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isTransientFirestoreNetworkError(e)) {
                val restRes = deleteDocumentViaRest(path)
                if (restRes.isSuccess) return restRes
            }
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun publishReleaseConfig(
        draft: AdminReleaseDraft,
        adminUid: String
    ): Result<Unit> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("Sign in required"))
        if (adminUid != signedUid) {
            return Result.failure(IllegalStateException("Invalid admin UID"))
        }
        val ver = draft.latestVersion.trim().removePrefix("v").removePrefix("V").take(32)
        if (ver.isBlank()) {
            return Result.failure(IllegalArgumentException("Version is required"))
        }
        val cleanCode = maxOf(1, draft.latestVersionCode)
        val cleanAr = draft.changelogAr.trim().take(1500)
        val cleanEn = draft.changelogEn.trim().take(1500)
        val cleanApk = draft.apkDownloadUrl.trim().take(600)
        val cleanStore = draft.storeUrl.trim().take(600)
        val cleanRepo = draft.githubRepo.trim().take(160)
        val path = "$APP_CONFIG_COLLECTION/$RELEASE_DOC_ID"
        return try {
            val payload = hashMapOf<String, Any>(
                "latestVersion" to ver,
                "latestVersionCode" to cleanCode,
                "changelogAr" to cleanAr,
                "changelogEn" to cleanEn,
                "apkDownloadUrl" to cleanApk,
                "storeUrl" to cleanStore,
                "githubRepo" to cleanRepo,
                "isActive" to draft.isActive,
                "forceUpdate" to draft.forceUpdate,
                "updatedByUid" to adminUid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            withTimeout(4_500L) {
                fs.collection(APP_CONFIG_COLLECTION).document(RELEASE_DOC_ID).set(payload).await()
            }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "SDK publishReleaseConfig timed out, trying REST API fallback: $path")
            publishReleaseConfigViaRest(
                ver = ver,
                code = cleanCode,
                changelogAr = cleanAr,
                changelogEn = cleanEn,
                apkDownloadUrl = cleanApk,
                storeUrl = cleanStore,
                githubRepo = cleanRepo,
                isActive = draft.isActive,
                forceUpdate = draft.forceUpdate,
                adminUid = adminUid
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isTransientFirestoreNetworkError(e)) {
                val restRes = publishReleaseConfigViaRest(
                    ver = ver,
                    code = cleanCode,
                    changelogAr = cleanAr,
                    changelogEn = cleanEn,
                    apkDownloadUrl = cleanApk,
                    storeUrl = cleanStore,
                    githubRepo = cleanRepo,
                    isActive = draft.isActive,
                    forceUpdate = draft.forceUpdate,
                    adminUid = adminUid
                )
                if (restRes.isSuccess) return restRes
            }
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteReleaseConfig(): Result<Unit> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        if (currentVerifiedUid() == null) {
            return Result.failure(IllegalStateException("Sign in required"))
        }
        val path = "$APP_CONFIG_COLLECTION/$RELEASE_DOC_ID"
        return try {
            withTimeout(4_500L) {
                fs.collection(APP_CONFIG_COLLECTION).document(RELEASE_DOC_ID).delete().await()
            }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "SDK deleteReleaseConfig timed out, trying REST API fallback: $path")
            deleteDocumentViaRest(path)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isTransientFirestoreNetworkError(e)) {
                val restRes = deleteDocumentViaRest(path)
                if (restRes.isSuccess) return restRes
            }
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    /**
     * Cancels/deactivates any accidental release update alert globally while optionally
     * preserving the configured GitHub repository slug so future GitHub releases still work.
     */
    suspend fun clearActiveReleaseAlert(
        adminUid: String,
        currentAppVersion: String,
        currentAppCode: Int,
        preservedGithubRepo: String = ""
    ): Result<Unit> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("Sign in required"))
        if (adminUid != signedUid) {
            return Result.failure(IllegalStateException("Invalid admin UID"))
        }
        val path = "$APP_CONFIG_COLLECTION/$RELEASE_DOC_ID"
        return try {
            val cleanRepo = preservedGithubRepo.trim().take(160)
            withTimeout(4_500L) {
                if (cleanRepo.isBlank()) {
                    fs.collection(APP_CONFIG_COLLECTION).document(RELEASE_DOC_ID).delete().await()
                } else {
                    val payload = hashMapOf<String, Any>(
                        "latestVersion" to currentAppVersion.trim().ifBlank { "1.0.0" }.take(32),
                        "latestVersionCode" to maxOf(1, currentAppCode),
                        "changelogAr" to "",
                        "changelogEn" to "",
                        "apkDownloadUrl" to "",
                        "storeUrl" to "",
                        "githubRepo" to cleanRepo,
                        "isActive" to false,
                        "forceUpdate" to false,
                        "updatedByUid" to adminUid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    fs.collection(APP_CONFIG_COLLECTION).document(RELEASE_DOC_ID).set(payload).await()
                }
            }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            deleteDocumentViaRest(path)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isTransientFirestoreNetworkError(e)) {
                val restRes = deleteDocumentViaRest(path)
                if (restRes.isSuccess) return restRes
            }
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun clearUpdatePriorityBroadcasts(): Result<Int> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        if (currentVerifiedUid() == null) {
            return Result.failure(IllegalStateException("Sign in required"))
        }
        return try {
            withTimeout(4_500L) {
                val snap = fs.collection(BROADCASTS_COLLECTION)
                    .limit(50)
                    .get()
                    .await()
                var removed = 0
                val batch = fs.batch()
                snap.documents.forEach { doc ->
                    val prio = doc.getString("priority")?.trim()?.lowercase().orEmpty()
                    if (prio == "update") {
                        batch.delete(doc.reference)
                        removed++
                    }
                }
                if (removed > 0) {
                    batch.commit().await()
                }
                Result.success(removed)
            }
        } catch (e: TimeoutCancellationException) {
            clearUpdatePriorityBroadcastsViaRest()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isTransientFirestoreNetworkError(e)) {
                val restRes = clearUpdatePriorityBroadcastsViaRest()
                if (restRes.isSuccess) return restRes
            }
            handleFirestoreError(e, OperationType.DELETE, BROADCASTS_COLLECTION)
            Result.failure(e)
        }
    }

    suspend fun fetchBroadcastsViaRest(): Result<List<BroadcastNotification>> {
        val (dbRoot, token) = resolveRestAuth()
            ?: return Result.failure(IllegalStateException("REST auth unavailable"))
        val url = "https://firestore.googleapis.com/v1/$dbRoot/documents/$BROADCASTS_COLLECTION?pageSize=50"
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .get()
                    .header("Authorization", "Bearer $token")
                    .build()
                restClient.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(
                            IllegalStateException(parseFirestoreRestError(resp.code, bodyStr))
                        )
                    }
                    if (bodyStr.isBlank()) return@withContext Result.success(emptyList())
                    val root = JSONObject(bodyStr)
                    val docs = root.optJSONArray("documents") ?: return@withContext Result.success(emptyList())
                    val list = buildList {
                        for (i in 0 until docs.length()) {
                            val obj = docs.optJSONObject(i) ?: continue
                            parseRestBroadcastDoc(obj)?.let { add(it) }
                        }
                    }.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                    Result.success(list)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun fetchReleaseConfigViaRest(): Result<AppReleaseInfo?> {
        val (dbRoot, token) = resolveRestAuth()
            ?: return Result.failure(IllegalStateException("REST auth unavailable"))
        val url = "https://firestore.googleapis.com/v1/$dbRoot/documents/$APP_CONFIG_COLLECTION/$RELEASE_DOC_ID"
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .get()
                    .header("Authorization", "Bearer $token")
                    .build()
                restClient.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (resp.code == 404) {
                        return@withContext Result.success(null)
                    }
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(
                            IllegalStateException(parseFirestoreRestError(resp.code, bodyStr))
                        )
                    }
                    val doc = JSONObject(bodyStr)
                    val fields = doc.optJSONObject("fields") ?: return@withContext Result.success(null)
                    val ver = fields.restString("latestVersion").trim()
                    val active = fields.restBoolean("isActive", defaultValue = true)
                    if (ver.isBlank()) return@withContext Result.success(null)
                    Result.success(
                        AppReleaseInfo(
                            latestVersion = ver,
                            latestVersionCode = fields.restInt("latestVersionCode", defaultValue = 1),
                            changelogAr = fields.restString("changelogAr"),
                            changelogEn = fields.restString("changelogEn"),
                            apkDownloadUrl = fields.restString("apkDownloadUrl"),
                            storeUrl = fields.restString("storeUrl"),
                            githubRepo = fields.restString("githubRepo"),
                            isActive = active,
                            forceUpdate = if (active) fields.restBoolean("forceUpdate", false) else false,
                            source = ReleaseSource.FIRESTORE,
                            publishedAtMs = fields.restTimestamp("updatedAt")?.toDate()?.time ?: System.currentTimeMillis()
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    private fun isTransientFirestoreNetworkError(err: Throwable): Boolean {
        val fsErr = generateSequence(err) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        return fsErr?.code == FirebaseFirestoreException.Code.UNAVAILABLE ||
            fsErr?.code == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED
    }

    private suspend fun resolveRestAuth(): Pair<String, String>? {
        val user = auth?.currentUser ?: return null
        val projectId = runCatching { FirebaseApp.getInstance().options.projectId }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: return null
        val dbId = runCatching { appContext?.getString(R.string.firestore_database_id) }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: "(default)"
        val token = try {
            withTimeout(5_000L) {
                user.getIdToken(false).await()?.token
                    ?.takeIf { it.isNotBlank() }
                    ?: user.getIdToken(true).await()?.token
            }
        } catch (_: Exception) {
            null
        } ?: return null
        return "projects/$projectId/databases/$dbId" to token
    }

    private suspend fun deleteDocumentViaRest(docPath: String): Result<Unit> {
        val (dbRoot, token) = resolveRestAuth()
            ?: return Result.failure(IllegalStateException("انتهت مهلة الاتصال بـ Firestore (10 ثوانٍ)"))
        val url = "https://firestore.googleapis.com/v1/$dbRoot/documents/$docPath"
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .delete()
                    .header("Authorization", "Bearer $token")
                    .build()
                restClient.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (resp.isSuccessful || resp.code == 404) {
                        Result.success(Unit)
                    } else {
                        Result.failure(IllegalStateException(parseFirestoreRestError(resp.code, bodyStr)))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    private suspend fun publishBroadcastViaRest(
        docId: String,
        title: String,
        body: String,
        priority: String,
        actionUrl: String,
        versionTag: String,
        authorUid: String,
        authorName: String
    ): Result<String> {
        val (dbRoot, token) = resolveRestAuth()
            ?: return Result.failure(IllegalStateException("انتهت مهلة الاتصال بـ Firestore (10 ثوانٍ)"))
        val url = "https://firestore.googleapis.com/v1/$dbRoot/documents:commit"
        val docName = "$dbRoot/documents/$BROADCASTS_COLLECTION/$docId"
        val fieldsJson = JSONObject().apply {
            put("title", JSONObject().put("stringValue", title))
            put("message", JSONObject().put("stringValue", body))
            put("body", JSONObject().put("stringValue", body))
            put("active", JSONObject().put("booleanValue", true))
            put("priority", JSONObject().put("stringValue", priority))
            put("actionUrl", JSONObject().put("stringValue", actionUrl))
            put("versionTag", JSONObject().put("stringValue", versionTag))
            put("authorUid", JSONObject().put("stringValue", authorUid))
            put("authorName", JSONObject().put("stringValue", authorName))
        }
        val writeJson = JSONObject().apply {
            put("update", JSONObject().apply {
                put("name", docName)
                put("fields", fieldsJson)
            })
            put("updateTransforms", JSONArray().put(
                JSONObject().apply {
                    put("fieldPath", "createdAt")
                    put("setToServerValue", "REQUEST_TIME")
                }
            ))
        }
        val payloadJson = JSONObject().put("writes", JSONArray().put(writeJson)).toString()
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .header("Authorization", "Bearer $token")
                    .build()
                restClient.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        Result.success(docId)
                    } else {
                        Result.failure(IllegalStateException(parseFirestoreRestError(resp.code, bodyStr)))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    private suspend fun publishReleaseConfigViaRest(
        ver: String,
        code: Int,
        changelogAr: String,
        changelogEn: String,
        apkDownloadUrl: String,
        storeUrl: String,
        githubRepo: String,
        isActive: Boolean,
        forceUpdate: Boolean,
        adminUid: String
    ): Result<Unit> {
        val (dbRoot, token) = resolveRestAuth()
            ?: return Result.failure(IllegalStateException("انتهت مهلة الاتصال بـ Firestore (10 ثوانٍ)"))
        val url = "https://firestore.googleapis.com/v1/$dbRoot/documents:commit"
        val docName = "$dbRoot/documents/$APP_CONFIG_COLLECTION/$RELEASE_DOC_ID"
        val fieldsJson = JSONObject().apply {
            put("latestVersion", JSONObject().put("stringValue", ver))
            put("latestVersionCode", JSONObject().put("integerValue", code.toString()))
            put("changelogAr", JSONObject().put("stringValue", changelogAr))
            put("changelogEn", JSONObject().put("stringValue", changelogEn))
            put("apkDownloadUrl", JSONObject().put("stringValue", apkDownloadUrl))
            put("storeUrl", JSONObject().put("stringValue", storeUrl))
            put("githubRepo", JSONObject().put("stringValue", githubRepo))
            put("isActive", JSONObject().put("booleanValue", isActive))
            put("forceUpdate", JSONObject().put("booleanValue", forceUpdate))
            put("updatedByUid", JSONObject().put("stringValue", adminUid))
        }
        val writeJson = JSONObject().apply {
            put("update", JSONObject().apply {
                put("name", docName)
                put("fields", fieldsJson)
            })
            put("updateTransforms", JSONArray().put(
                JSONObject().apply {
                    put("fieldPath", "updatedAt")
                    put("setToServerValue", "REQUEST_TIME")
                }
            ))
        }
        val payloadJson = JSONObject().put("writes", JSONArray().put(writeJson)).toString()
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .header("Authorization", "Bearer $token")
                    .build()
                restClient.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        Result.success(Unit)
                    } else {
                        Result.failure(IllegalStateException(parseFirestoreRestError(resp.code, bodyStr)))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    private suspend fun clearUpdatePriorityBroadcastsViaRest(): Result<Int> {
        val listRes = fetchBroadcastsViaRest()
        val list = listRes.getOrElse { return Result.failure(it) }
        var removed = 0
        for (bc in list) {
            if (bc.priority.equals("update", ignoreCase = true) && bc.id.isNotBlank()) {
                val delRes = deleteDocumentViaRest("$BROADCASTS_COLLECTION/${bc.id}")
                if (delRes.isSuccess) removed++
            }
        }
        return Result.success(removed)
    }

    private fun parseFirestoreRestError(httpCode: Int, rawBody: String): String {
        val parsedMsg = runCatching {
            JSONObject(rawBody).optJSONObject("error")?.optString("message").orEmpty()
        }.getOrNull().orEmpty()
        return if (parsedMsg.isNotBlank()) "HTTP $httpCode: $parsedMsg" else "HTTP $httpCode"
    }

    private fun parseRestBroadcastDoc(doc: JSONObject): BroadcastNotification? {
        val name = doc.optString("name").trim()
        val docId = name.substringAfterLast('/').trim()
        if (docId.isBlank()) return null
        val fields = doc.optJSONObject("fields") ?: return null
        val activeFlag = fields.restBoolean("active", defaultValue = true)
        if (!activeFlag) return null

        val resolvedTitle = listOf(
            fields.restString("title"),
            fields.restString("heading"),
            fields.restString("subject")
        ).firstOrNull { it.isNotBlank() }?.trim().orEmpty()

        val msgField = fields.restString("message").trim()
        val bodyField = fields.restString("body").trim()
        val textField = fields.restString("text").trim()
        val contentField = fields.restString("content").trim()
        val descField = fields.restString("description").trim()
        val resolvedMessage = listOf(msgField, bodyField, textField, contentField, descField)
            .firstOrNull { it.isNotBlank() }
            .orEmpty()

        if (resolvedTitle.isBlank() && resolvedMessage.isBlank()) return null

        return BroadcastNotification(
            id = docId,
            title = resolvedTitle.ifBlank { "Tunify" },
            body = resolvedMessage,
            message = msgField.ifBlank { resolvedMessage },
            text = textField,
            content = contentField,
            description = descField,
            active = activeFlag,
            priority = fields.restString("priority").trim().ifBlank { "normal" },
            actionUrl = fields.restString("actionUrl").trim(),
            versionTag = fields.restString("versionTag").ifBlank { fields.restString("version") }.trim(),
            authorUid = fields.restString("authorUid").trim(),
            authorName = fields.restString("authorName").trim(),
            createdAt = fields.restTimestamp("createdAt")
        )
    }

    private fun JSONObject.restString(key: String): String =
        optJSONObject(key)?.optString("stringValue").orEmpty()

    private fun JSONObject.restBoolean(key: String, defaultValue: Boolean): Boolean {
        val obj = optJSONObject(key) ?: return defaultValue
        return if (obj.has("booleanValue")) obj.optBoolean("booleanValue", defaultValue) else defaultValue
    }

    private fun JSONObject.restInt(key: String, defaultValue: Int): Int {
        val obj = optJSONObject(key) ?: return defaultValue
        val strVal = obj.optString("integerValue")
        return strVal.toIntOrNull() ?: if (obj.has("integerValue")) obj.optInt("integerValue", defaultValue) else defaultValue
    }

    private fun JSONObject.restTimestamp(key: String): Timestamp? {
        val raw = optJSONObject(key)?.optString("timestampValue")?.trim().orEmpty()
        if (raw.isBlank()) return null
        return runCatching {
            val clean = raw.substringBefore('.').removeSuffix("Z")
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val parsed: Date = sdf.parse(clean) ?: return null
            Timestamp(parsed)
        }.getOrNull()
    }

    private fun DocumentSnapshot.toPublicUserProfile(): PublicUserProfile? {
        if (!exists()) return null
        val uidVal = getString("uid")?.takeIf { it.isNotBlank() } ?: id
        val previewRaw = get("followedArtistsPreview") as? List<*>
        val previews = previewRaw.orEmpty().mapNotNull { entry ->
            val m = entry as? Map<*, *> ?: return@mapNotNull null
            val name = (m["name"] as? String)?.trim().orEmpty()
            if (name.isBlank()) return@mapNotNull null
            PublicFollowedArtistPreview(
                name = name,
                avatarUrl = (m["avatarUrl"] as? String)?.trim().orEmpty(),
                genre = (m["genre"] as? String)?.trim().orEmpty()
            )
        }
        return PublicUserProfile(
            uid = uidVal,
            displayName = getString("displayName").orEmpty().ifBlank { "Tunify Listener" },
            handle = getString("handle").orEmpty(),
            inviteCode = getString("inviteCode").orEmpty(),
            avatarUrl = getString("avatarUrl").orEmpty(),
            shareListeningStatus = getBoolean("shareListeningStatus") ?: true,
            nowPlayingTitle = getString("nowPlayingTitle").orEmpty(),
            nowPlayingArtist = getString("nowPlayingArtist").orEmpty(),
            playingNow = getBoolean("playingNow") ?: false,
            friendsCount = (getLong("friendsCount") ?: 0L).toInt(),
            followingArtistsCount = (getLong("followingArtistsCount") ?: 0L).toInt(),
            totalListeningSeconds = getLong("totalListeningSeconds") ?: 0L,
            totalPlays = (getLong("totalPlays") ?: 0L).toInt(),
            topTrackTitle = getString("topTrackTitle").orEmpty(),
            topTrackArtist = getString("topTrackArtist").orEmpty(),
            topTrackCoverUrl = getString("topTrackCoverUrl").orEmpty(),
            topArtistName = getString("topArtistName").orEmpty(),
            topArtistNameAr = getString("topArtistNameAr").orEmpty(),
            topArtistAvatarUrl = getString("topArtistAvatarUrl").orEmpty(),
            followedArtistsPreview = previews,
            emailMasked = getString("emailMasked").orEmpty(),
            lastActive = getTimestamp("lastActive", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE),
            updatedAt = getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        )
    }

    internal fun DocumentSnapshot.toBroadcastNotification(): BroadcastNotification? {
        if (!exists()) return null
        val activeFlag = getBoolean("active") ?: true
        if (!activeFlag) return null

        val resolvedTitle = listOf(
            getString("title"),
            getString("heading"),
            getString("subject")
        ).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()

        val msgField = getString("message")?.trim().orEmpty()
        val bodyField = getString("body")?.trim().orEmpty()
        val textField = getString("text")?.trim().orEmpty()
        val contentField = getString("content")?.trim().orEmpty()
        val descField = getString("description")?.trim().orEmpty()

        val resolvedMessage = listOf(msgField, bodyField, textField, contentField, descField)
            .firstOrNull { it.isNotBlank() }
            .orEmpty()

        if (resolvedTitle.isBlank() && resolvedMessage.isBlank()) return null

        return BroadcastNotification(
            id = id,
            title = resolvedTitle.ifBlank { "Tunify" },
            body = resolvedMessage,
            message = msgField.ifBlank { resolvedMessage },
            text = textField,
            content = contentField,
            description = descField,
            active = activeFlag,
            priority = getString("priority")?.trim().orEmpty().ifBlank { "normal" },
            actionUrl = getString("actionUrl")?.trim().orEmpty(),
            versionTag = (getString("versionTag") ?: getString("version"))?.trim().orEmpty(),
            authorUid = getString("authorUid")?.trim().orEmpty(),
            authorName = getString("authorName")?.trim().orEmpty(),
            createdAt = getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        )
    }
}
