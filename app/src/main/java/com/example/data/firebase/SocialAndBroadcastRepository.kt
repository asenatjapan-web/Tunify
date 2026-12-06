package com.example.data.firebase

import android.content.Context
import android.util.Log
import com.example.R
import com.example.model.AppReleaseInfo
import com.example.model.BroadcastNotification
import com.example.model.FriendRequestModel
import com.example.model.FriendshipModel
import com.example.model.PublicUserProfile
import com.example.model.ReleaseSource
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

object TunifyAdminConfig {
    val ADMIN_EMAILS: Set<String> = setOf("asenatjapan@gmail.com")

    fun isAuthorizedAdmin(email: String?, hasAdminMarkerDoc: Boolean = false): Boolean {
        if (hasAdminMarkerDoc) return true
        val normalized = email?.trim()?.lowercase().orEmpty()
        return normalized.isNotBlank() && normalized in ADMIN_EMAILS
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
    val forceUpdate: Boolean
)

/**
 * Manages Friends discovery/live-listening status, Global Broadcasts, and App Release Config
 * in Firestore using the provisioned named database ID (`R.string.firestore_database_id`).
 */
class SocialAndBroadcastRepository(
    private val db: FirebaseFirestore?,
    private val auth: FirebaseAuth?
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
        }
    )

    companion object {
        private const val TAG = "SocialBroadcastRepo"
        private const val DIR_COLLECTION = "user_directory"
        private const val REQUESTS_COLLECTION = "friend_requests"
        private const val FRIENDSHIPS_COLLECTION = "friendships"
        private const val APP_CONFIG_COLLECTION = "app_config"
        private const val RELEASE_DOC_ID = "release"
        private const val BROADCASTS_COLLECTION = "broadcasts"
        private const val ADMINS_COLLECTION = "admins"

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
            val snap = fs.collection(ADMINS_COLLECTION).document(uid).get().await()
            snap.exists()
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
                "updatedAt" to FieldValue.serverTimestamp()
            )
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
                    playingNow = shareListeningStatus && playingNow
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
        val uniqueIds = uids.filter { it.isNotBlank() }.distinct().take(25)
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
                            forceUpdate = snapshot.getBoolean("forceUpdate") ?: false,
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
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(30)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        handleFirestoreError(error, OperationType.LIST, BROADCASTS_COLLECTION)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents?.mapNotNull { doc ->
                        runCatching {
                            doc.toObject(
                                BroadcastNotification::class.java,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                            )
                        }.getOrNull()
                    } ?: emptyList()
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
            return Result.failure(IllegalArgumentException("Title and body are required"))
        }

        val docId = "bc_${System.currentTimeMillis()}_${UUID.randomUUID().toString().replace("-", "").take(6)}"
        val path = "$BROADCASTS_COLLECTION/$docId"
        return try {
            val payload = hashMapOf<String, Any>(
                "title" to cleanTitle,
                "body" to cleanBody,
                "priority" to draft.priority.lowercase().let {
                    if (it in listOf("normal", "important", "update")) it else "normal"
                },
                "actionUrl" to draft.actionUrl.trim().take(600),
                "versionTag" to draft.versionTag.trim().take(40),
                "authorUid" to authorUid,
                "authorName" to authorName.trim().ifBlank { "Tunify Admin" }.take(80),
                "createdAt" to FieldValue.serverTimestamp()
            )
            fs.collection(BROADCASTS_COLLECTION).document(docId).set(payload).await()
            Result.success(docId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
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
            fs.collection(BROADCASTS_COLLECTION).document(broadcastId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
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
        val path = "$APP_CONFIG_COLLECTION/$RELEASE_DOC_ID"
        return try {
            val payload = hashMapOf<String, Any>(
                "latestVersion" to ver,
                "latestVersionCode" to maxOf(1, draft.latestVersionCode),
                "changelogAr" to draft.changelogAr.trim().take(1500),
                "changelogEn" to draft.changelogEn.trim().take(1500),
                "apkDownloadUrl" to draft.apkDownloadUrl.trim().take(600),
                "storeUrl" to draft.storeUrl.trim().take(600),
                "githubRepo" to draft.githubRepo.trim().take(160),
                "forceUpdate" to draft.forceUpdate,
                "updatedByUid" to adminUid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            fs.collection(APP_CONFIG_COLLECTION).document(RELEASE_DOC_ID).set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    private fun DocumentSnapshot.toPublicUserProfile(): PublicUserProfile? {
        if (!exists()) return null
        val uidVal = getString("uid")?.takeIf { it.isNotBlank() } ?: id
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
            updatedAt = getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        )
    }
}
