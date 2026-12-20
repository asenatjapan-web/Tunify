package com.example.data.firebase

import android.content.Context
import android.util.Log
import com.example.R
import com.example.model.PublicUserProfile
import com.example.model.SharedPlaylist
import com.example.model.SharedPlaylistCollaborator
import com.example.model.SharedPlaylistTrack
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import java.util.UUID

/**
 * Manages collaborative playlists (`shared_playlists/{playlistId}`) in Cloud Firestore
 * using the provisioned named database ID (`R.string.firestore_database_id`).
 */
class SharedPlaylistRepository(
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
        private const val TAG = "SharedPlaylistRepo"
        private const val COLLECTION = "shared_playlists"
        private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

        fun generateShortPlaylistCode(seed: String = UUID.randomUUID().toString()): String {
            val clean = seed.filter { it.isLetterOrDigit() }.uppercase()
            val suffix = buildString {
                for (i in 0 until 4) {
                    val ch = clean.getOrNull(i)
                    if (ch != null && ch in CODE_ALPHABET) {
                        append(ch)
                    } else {
                        val idx = ((seed.hashCode().ushr(i * 5)) and 0x1F) % CODE_ALPHABET.length
                        append(CODE_ALPHABET[idx])
                    }
                }
            }
            return "TUNIFY-$suffix"
        }

        fun normalizePlaylistCode(raw: String): String {
            val trimmed = raw.trim().uppercase().replace(" ", "")
            if (trimmed.isBlank()) return ""
            return if (trimmed.startsWith("TUNIFY-")) trimmed else "TUNIFY-${trimmed.removePrefix("TUN-")}"
        }
    }

    private fun currentVerifiedUid(): String? {
        return try {
            auth?.currentUser?.uid?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    fun observeMySharedPlaylists(uid: String): Flow<List<SharedPlaylist>> {
        val fs = db ?: return flowOf(emptyList())
        if (uid.isBlank() || currentVerifiedUid() != uid) return flowOf(emptyList())
        return callbackFlow {
            val listener = fs.collection(COLLECTION)
                .whereArrayContains("memberUids", uid)
                .limit(30)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        handleFirestoreError(error, OperationType.LIST, COLLECTION)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents
                        ?.mapNotNull { it.toSharedPlaylist() }
                        ?.sortedByDescending { it.updatedAtMs }
                        ?: emptyList()
                    trySend(list)
                }
            awaitClose { listener.remove() }
        }
    }

    fun observeSharedPlaylist(playlistId: String): Flow<SharedPlaylist?> {
        val fs = db ?: return flowOf(null)
        if (playlistId.isBlank() || currentVerifiedUid() == null) return flowOf(null)
        return callbackFlow {
            val listener = fs.collection(COLLECTION).document(playlistId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        handleFirestoreError(error, OperationType.GET, "$COLLECTION/$playlistId")
                        return@addSnapshotListener
                    }
                    trySend(snapshot?.toSharedPlaylist())
                }
            awaitClose { listener.remove() }
        }
    }

    suspend fun fetchPublicSharedPlaylistsForUser(targetUid: String): Result<List<SharedPlaylist>> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        if (targetUid.isBlank() || currentVerifiedUid() == null) {
            return Result.failure(IllegalStateException("Sign in required"))
        }
        return try {
            val snap = fs.collection(COLLECTION)
                .whereArrayContains("memberUids", targetUid)
                .limit(30)
                .get()
                .await()
            val list = snap.documents
                .mapNotNull { it.toSharedPlaylist() }
                .filter { it.isPublic || currentVerifiedUid() in it.memberUids }
                .sortedByDescending { it.updatedAtMs }
            Result.success(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, COLLECTION)
            Result.failure(e)
        }
    }

    suspend fun createSharedPlaylist(
        name: String,
        description: String,
        coverUri: String?,
        owner: PublicUserProfile,
        initialTracks: List<SharedPlaylistTrack>
    ): Result<SharedPlaylist> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("User not signed in"))
        if (owner.uid != signedUid) {
            return Result.failure(IllegalStateException("Cross-user write rejected"))
        }

        val docId = "sp_${System.currentTimeMillis()}_${UUID.randomUUID().toString().replace("-", "").take(6)}"
        val cleanName = name.trim().ifBlank { "Shared Playlist" }.take(120)
        val cleanDesc = description.trim().take(300)
        val cleanCover = coverUri?.trim()?.take(600).orEmpty()
        val cleanOwnerName = owner.displayName.trim().ifBlank { "Tunify Listener" }.take(80)
        val inviteCode = generateShortPlaylistCode(docId)
        val nowMs = System.currentTimeMillis()

        val ownerCollab = SharedPlaylistCollaborator(
            uid = owner.uid,
            name = cleanOwnerName,
            handle = owner.handle,
            avatarUrl = owner.avatarUrl
        )
        val boundedTracks = initialTracks.take(200)
        val payload = hashMapOf<String, Any>(
            "name" to cleanName,
            "description" to cleanDesc,
            "ownerUid" to owner.uid,
            "ownerName" to cleanOwnerName,
            "inviteCode" to inviteCode,
            "coverUri" to cleanCover,
            "isPublic" to true,
            "memberUids" to listOf(owner.uid),
            "collaborators" to mapOf(owner.uid to ownerCollab.toMap()),
            "tracks" to boundedTracks.map { it.toMap() },
            "updatedAtMs" to nowMs,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )

        val path = "$COLLECTION/$docId"
        return try {
            fs.collection(COLLECTION).document(docId).set(payload).await()
            Result.success(
                SharedPlaylist(
                    id = docId,
                    name = cleanName,
                    description = cleanDesc,
                    ownerUid = owner.uid,
                    ownerName = cleanOwnerName,
                    inviteCode = inviteCode,
                    coverUri = cleanCover,
                    isPublic = true,
                    memberUids = listOf(owner.uid),
                    collaborators = mapOf(owner.uid to ownerCollab),
                    tracks = boundedTracks,
                    updatedAtMs = nowMs
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun inviteFriendToPlaylist(
        playlistId: String,
        friend: PublicUserProfile
    ): Result<Unit> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("Sign in required"))
        if (playlistId.isBlank() || friend.uid.isBlank()) {
            return Result.failure(IllegalArgumentException("Invalid invite target"))
        }
        val path = "$COLLECTION/$playlistId"
        return try {
            val docRef = fs.collection(COLLECTION).document(playlistId)
            val snap = docRef.get().await()
            val playlist = snap.toSharedPlaylist()
                ?: return Result.failure(IllegalStateException("Playlist not found"))
            if (signedUid !in playlist.memberUids) {
                return Result.failure(IllegalStateException("Only members can invite"))
            }
            if (friend.uid in playlist.memberUids) {
                return Result.success(Unit)
            }
            if (playlist.memberUids.size >= 25) {
                return Result.failure(IllegalStateException("Playlist collaborator limit reached"))
            }

            val updatedMembers = (playlist.memberUids + friend.uid).distinct().take(25)
            val updatedCollabs = playlist.collaborators.toMutableMap().apply {
                this[friend.uid] = SharedPlaylistCollaborator(
                    uid = friend.uid,
                    name = friend.displayName.ifBlank { "Tunify Friend" },
                    handle = friend.handle,
                    avatarUrl = friend.avatarUrl
                )
            }
            val updates = mapOf(
                "memberUids" to updatedMembers,
                "collaborators" to updatedCollabs.mapValues { it.value.toMap() },
                "updatedAtMs" to System.currentTimeMillis(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun joinSharedPlaylistByCode(
        rawCode: String,
        joiner: PublicUserProfile
    ): Result<SharedPlaylist> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("Sign in required"))
        if (joiner.uid != signedUid) {
            return Result.failure(IllegalStateException("Invalid member"))
        }
        val normalizedCode = normalizePlaylistCode(rawCode)
        if (normalizedCode.length < 6) {
            return Result.failure(IllegalArgumentException("Invalid invite code"))
        }

        return try {
            val querySnap = fs.collection(COLLECTION)
                .whereEqualTo("inviteCode", normalizedCode)
                .limit(5)
                .get()
                .await()
            val doc = querySnap.documents.firstOrNull()
                ?: return Result.failure(NoSuchElementException("Playlist not found"))
            val playlist = doc.toSharedPlaylist()
                ?: return Result.failure(NoSuchElementException("Playlist not found"))

            if (signedUid in playlist.memberUids) {
                return Result.success(playlist)
            }
            if (playlist.memberUids.size >= 25) {
                return Result.failure(IllegalStateException("Playlist is full"))
            }

            val updatedMembers = playlist.memberUids + signedUid
            val joinerCollab = SharedPlaylistCollaborator(
                uid = signedUid,
                name = joiner.displayName.ifBlank { "Tunify Friend" },
                handle = joiner.handle,
                avatarUrl = joiner.avatarUrl
            )
            val updatedCollabs = playlist.collaborators.toMutableMap().apply {
                this[signedUid] = joinerCollab
            }
            val updates = mapOf(
                "memberUids" to updatedMembers,
                "collaborators" to updatedCollabs.mapValues { it.value.toMap() },
                "updatedAtMs" to System.currentTimeMillis(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            fs.collection(COLLECTION).document(doc.id).update(updates).await()
            Result.success(
                playlist.copy(
                    memberUids = updatedMembers,
                    collaborators = updatedCollabs,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, COLLECTION)
            Result.failure(e)
        }
    }

    suspend fun addTrackToSharedPlaylist(
        playlistId: String,
        track: SharedPlaylistTrack
    ): Result<Unit> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("Sign in required"))
        val path = "$COLLECTION/$playlistId"
        return try {
            val docRef = fs.collection(COLLECTION).document(playlistId)
            val playlist = docRef.get().await().toSharedPlaylist()
                ?: return Result.failure(IllegalStateException("Playlist not found"))
            if (signedUid !in playlist.memberUids) {
                return Result.failure(IllegalStateException("Not a playlist member"))
            }
            if (playlist.tracks.size >= 200) {
                return Result.failure(IllegalStateException("Track limit reached (200)"))
            }
            val alreadyPresent = playlist.tracks.any { existing ->
                (track.sourceUrl.isNotBlank() && existing.sourceUrl == track.sourceUrl) ||
                    (existing.title.equals(track.title, ignoreCase = true) &&
                        existing.artist.equals(track.artist, ignoreCase = true))
            }
            if (alreadyPresent) return Result.success(Unit)

            val updatedTracks = playlist.tracks + track
            docRef.update(
                mapOf(
                    "tracks" to updatedTracks.map { it.toMap() },
                    "updatedAtMs" to System.currentTimeMillis(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun removeTrackFromSharedPlaylist(
        playlistId: String,
        trackId: String
    ): Result<Unit> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("Sign in required"))
        val path = "$COLLECTION/$playlistId"
        return try {
            val docRef = fs.collection(COLLECTION).document(playlistId)
            val playlist = docRef.get().await().toSharedPlaylist()
                ?: return Result.failure(IllegalStateException("Playlist not found"))
            if (signedUid !in playlist.memberUids) {
                return Result.failure(IllegalStateException("Not a playlist member"))
            }
            val updatedTracks = playlist.tracks.filterNot { it.trackId == trackId }
            docRef.update(
                mapOf(
                    "tracks" to updatedTracks.map { it.toMap() },
                    "updatedAtMs" to System.currentTimeMillis(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun reorderTrackInSharedPlaylist(
        playlistId: String,
        fromIndex: Int,
        toIndex: Int
    ): Result<Unit> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("Sign in required"))
        val path = "$COLLECTION/$playlistId"
        return try {
            val docRef = fs.collection(COLLECTION).document(playlistId)
            val playlist = docRef.get().await().toSharedPlaylist()
                ?: return Result.failure(IllegalStateException("Playlist not found"))
            if (signedUid !in playlist.memberUids) {
                return Result.failure(IllegalStateException("Not a playlist member"))
            }
            val list = playlist.tracks.toMutableList()
            if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) {
                return Result.success(Unit)
            }
            val moved = list.removeAt(fromIndex)
            list.add(toIndex, moved)
            docRef.update(
                mapOf(
                    "tracks" to list.map { it.toMap() },
                    "updatedAtMs" to System.currentTimeMillis(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteOrLeaveSharedPlaylist(
        playlistId: String,
        myUid: String
    ): Result<Unit> {
        val fs = db ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        val signedUid = currentVerifiedUid()
            ?: return Result.failure(IllegalStateException("Sign in required"))
        if (myUid != signedUid || playlistId.isBlank()) {
            return Result.failure(IllegalArgumentException("Invalid operation"))
        }
        val path = "$COLLECTION/$playlistId"
        return try {
            val docRef = fs.collection(COLLECTION).document(playlistId)
            val playlist = docRef.get().await().toSharedPlaylist()
                ?: return Result.success(Unit)
            if (playlist.ownerUid == signedUid) {
                docRef.delete().await()
            } else {
                val updatedMembers = playlist.memberUids.filterNot { it == signedUid }
                val updatedCollabs = playlist.collaborators.filterKeys { it != signedUid }
                docRef.update(
                    mapOf(
                        "memberUids" to updatedMembers,
                        "collaborators" to updatedCollabs.mapValues { it.value.toMap() },
                        "updatedAtMs" to System.currentTimeMillis(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    private fun DocumentSnapshot.toSharedPlaylist(): SharedPlaylist? {
        if (!exists()) return null
        val membersRaw = get("memberUids") as? List<*>
        val memberUids = membersRaw.orEmpty().mapNotNull { it as? String }

        val collabRaw = get("collaborators") as? Map<*, *>
        val collaborators = buildMap {
            collabRaw?.forEach { (k, v) ->
                val uid = k as? String ?: return@forEach
                val m = v as? Map<*, *> ?: return@forEach
                put(
                    uid,
                    SharedPlaylistCollaborator(
                        uid = (m["uid"] as? String).orEmpty().ifBlank { uid },
                        name = (m["name"] as? String).orEmpty().ifBlank { "Tunify" },
                        handle = (m["handle"] as? String).orEmpty(),
                        avatarUrl = (m["avatarUrl"] as? String).orEmpty()
                    )
                )
            }
        }

        val tracksRaw = get("tracks") as? List<*>
        val tracks = tracksRaw.orEmpty().mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            val title = (m["title"] as? String).orEmpty()
            if (title.isBlank()) return@mapNotNull null
            SharedPlaylistTrack(
                trackId = (m["trackId"] as? String).orEmpty()
                    .ifBlank { UUID.randomUUID().toString().take(8) },
                title = title,
                artist = (m["artist"] as? String).orEmpty(),
                album = (m["album"] as? String).orEmpty(),
                durationMs = (m["durationMs"] as? Number)?.toLong() ?: 0L,
                coverUri = (m["coverUri"] as? String).orEmpty(),
                sourceUrl = (m["sourceUrl"] as? String).orEmpty(),
                addedByUid = (m["addedByUid"] as? String).orEmpty(),
                addedByName = (m["addedByName"] as? String).orEmpty(),
                addedByAvatar = (m["addedByAvatar"] as? String).orEmpty(),
                addedAtMs = (m["addedAtMs"] as? Number)?.toLong() ?: 0L
            )
        }

        return SharedPlaylist(
            id = id,
            name = getString("name").orEmpty().ifBlank { "Shared Playlist" },
            description = getString("description").orEmpty(),
            ownerUid = getString("ownerUid").orEmpty(),
            ownerName = getString("ownerName").orEmpty(),
            inviteCode = getString("inviteCode").orEmpty(),
            coverUri = getString("coverUri").orEmpty(),
            isPublic = getBoolean("isPublic") ?: true,
            memberUids = memberUids,
            collaborators = collaborators,
            tracks = tracks,
            updatedAtMs = getLong("updatedAtMs") ?: 0L,
            createdAt = getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE),
            updatedAt = getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        )
    }

    private fun SharedPlaylistCollaborator.toMap(): Map<String, Any> = mapOf(
        "uid" to uid.take(128),
        "name" to name.trim().ifBlank { "Tunify" }.take(80),
        "handle" to handle.trim().take(40),
        "avatarUrl" to avatarUrl.trim().take(600)
    )

    private fun SharedPlaylistTrack.toMap(): Map<String, Any> = mapOf(
        "trackId" to trackId.take(64),
        "title" to title.trim().take(200),
        "artist" to artist.trim().take(160),
        "album" to album.trim().take(160),
        "durationMs" to maxOf(0L, durationMs),
        "coverUri" to coverUri.trim().take(600),
        "sourceUrl" to sourceUrl.trim().take(600),
        "addedByUid" to addedByUid.take(128),
        "addedByName" to addedByName.trim().take(80),
        "addedByAvatar" to addedByAvatar.trim().take(600),
        "addedAtMs" to maxOf(0L, addedAtMs)
    )
}
