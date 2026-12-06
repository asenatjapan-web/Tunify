package com.example.data.firebase

import android.content.Context
import android.util.Log
import com.example.R
import com.example.data.repository.MusicRepository
import com.example.model.Playlist
import com.example.model.Song
import com.example.model.UserProfile
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await

/**
 * Manages Firestore remote synchronization and cloud data persistence for user data,
 * with safe lazy Firebase binding targeting the provisioned Firestore database ID.
 */
class FirestoreSyncManager(
    context: Context? = null,
    firestoreInstance: FirebaseFirestore? = null
) {
    private val firestore: FirebaseFirestore? = firestoreInstance ?: try {
        val databaseId = context?.applicationContext?.getString(R.string.firestore_database_id)
        if (!databaseId.isNullOrBlank()) {
            FirebaseFirestore.getInstance(databaseId)
        } else {
            null
        }
    } catch (e: Exception) {
        Log.w(TAG, "FirebaseFirestore is not initialized or unavailable: ${e.message}")
        null
    }

    private fun canAccessCloud(userId: String): Boolean {
        if (firestore == null) return false
        if (userId.isBlank() || userId.startsWith("guest") || userId.startsWith("user_guest")) return false
        return try {
            val auth = com.google.firebase.auth.FirebaseAuth.getInstance()
            val uid = auth.currentUser?.uid
            !uid.isNullOrBlank() && uid == userId
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val TAG = "FirestoreSyncManager"
        private const val USERS_COLLECTION = "users"
        private const val FAVORITES_COLLECTION = "favorites"
        private const val LIBRARY_COLLECTION = "library"
        private const val PLAYLISTS_COLLECTION = "playlists"
        private const val ARTISTS_COLLECTION = "artists"
        private const val STATS_COLLECTION = "stats"
    }

    /**
     * Syncs a song into the user's remote cloud library in Firestore
     */
    suspend fun syncSongToCloudLibrary(userId: String, song: Song) {
        if (!canAccessCloud(userId)) return
        val fs = firestore ?: return
        try {
            val data = hashMapOf(
                "songId" to song.id,
                "title" to song.title,
                "artist" to song.artist,
                "album" to song.album,
                "durationMs" to song.durationMs,
                "coverUri" to song.coverUri,
                "sourceUrl" to song.sourceUrl,
                "isFavorite" to song.isFavorite,
                "timestamp" to System.currentTimeMillis()
            )
            fs.collection(USERS_COLLECTION)
                .document(userId)
                .collection(LIBRARY_COLLECTION)
                .document(song.id.toString())
                .set(data, SetOptions.merge())
                .await()
            Log.d(TAG, "Synced song ${song.title} to cloud library for user: $userId")
        } catch (e: Exception) {
            Log.w(TAG, "Error syncing song to cloud library", e)
        }
    }

    /**
     * Removes a song from the user's remote cloud library in Firestore
     */
    suspend fun removeSongFromCloudLibrary(userId: String, songId: Long) {
        if (!canAccessCloud(userId)) return
        val fs = firestore ?: return
        try {
            fs.collection(USERS_COLLECTION)
                .document(userId)
                .collection(LIBRARY_COLLECTION)
                .document(songId.toString())
                .delete()
                .await()
            Log.d(TAG, "Removed song $songId from cloud library for user: $userId")
        } catch (e: Exception) {
            Log.w(TAG, "Error removing song from cloud library", e)
        }
    }

    /**
     * Permanently deletes ALL matching documents for a song from BOTH `users/{uid}/library`
     * AND `users/{uid}/favorites` (matching by songId, sourceUrl/YouTube ID, or normalized title+artist)
     * so cloud sync NEVER resurrects a deleted song.
     */
    suspend fun deleteSongPermanentlyFromCloud(userId: String, song: Song) {
        if (!canAccessCloud(userId)) return
        val fs = firestore ?: return
        val targetYtId = com.example.download.AudioDownloadManager.extractYouTubeId(song.sourceUrl)

        val collections = listOf(LIBRARY_COLLECTION, FAVORITES_COLLECTION)
        for (col in collections) {
            try {
                val colRef = fs.collection(USERS_COLLECTION)
                    .document(userId)
                    .collection(col)

                // 1. Direct delete by current song ID
                if (song.id > 0L) {
                    runCatching { colRef.document(song.id.toString()).delete().await() }
                }

                // 2. Scan user's collection for any matching doc saved under a previous ID
                val snapshot = colRef.get().await()
                for (doc in snapshot.documents) {
                    val docSource = doc.getString("sourceUrl")
                    val docTitle = doc.getString("title")
                    val docArtist = doc.getString("artist")
                    val docYtId = com.example.download.AudioDownloadManager.extractYouTubeId(docSource)

                    val sameSource = !song.sourceUrl.isNullOrBlank() && (
                        docSource.equals(song.sourceUrl, ignoreCase = true) ||
                            (targetYtId != null && targetYtId == docYtId)
                        )
                    val sameMeta = com.example.download.AudioDownloadManager.isSameTitle(docTitle, song.title) &&
                        (com.example.util.ArtistNormalizer.isSameArtist(docArtist, song.artist) ||
                            com.example.util.ArtistNormalizer.isUnknownArtist(docArtist) ||
                            com.example.util.ArtistNormalizer.isUnknownArtist(song.artist))

                    if (sameSource || sameMeta) {
                        runCatching { doc.reference.delete().await() }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error permanently deleting song from $col for user $userId", e)
            }
        }
    }

    /**
     * Persists or updates the user profile in Firestore
     */
    suspend fun saveUserProfile(profile: UserProfile) {
        if (!canAccessCloud(profile.id)) return
        val fs = firestore ?: return
        try {
            val userMap = hashMapOf(
                "id" to profile.id,
                "displayName" to profile.displayName,
                "email" to profile.email,
                "avatarUri" to profile.avatarUri,
                "isSignedIn" to profile.isSignedIn,
                "isGoogleUser" to profile.isGoogleUser,
                "hasCompletedOnboarding" to profile.hasCompletedOnboarding,
                "lastUpdated" to System.currentTimeMillis()
            )
            fs.collection(USERS_COLLECTION)
                .document(profile.id)
                .set(userMap, SetOptions.merge())
                .await()
            Log.d(TAG, "Saved profile to Firestore for user: ${profile.id}")
        } catch (e: Exception) {
            Log.w(TAG, "Error saving profile to Firestore", e)
        }
    }

    /**
     * Syncs a song's favorite status to Firestore
     */
    suspend fun syncFavoriteSong(userId: String, song: Song, isFavorite: Boolean) {
        if (!canAccessCloud(userId)) return
        val fs = firestore ?: return
        try {
            val docRef = fs.collection(USERS_COLLECTION)
                .document(userId)
                .collection(FAVORITES_COLLECTION)
                .document(song.id.toString())

            if (isFavorite) {
                val data = hashMapOf(
                    "songId" to song.id,
                    "title" to song.title,
                    "artist" to song.artist,
                    "album" to song.album,
                    "durationMs" to song.durationMs,
                    "coverUri" to song.coverUri,
                    "sourceUrl" to song.sourceUrl,
                    "timestamp" to System.currentTimeMillis()
                )
                docRef.set(data, SetOptions.merge()).await()
            } else {
                docRef.delete().await()
            }
            Log.d(TAG, "Synced favorite for song: ${song.title} ($isFavorite)")
        } catch (e: Exception) {
            Log.w(TAG, "Error syncing favorite to Firestore", e)
        }
    }

    /**
     * Syncs a playlist and its metadata to Firestore
     */
    suspend fun syncPlaylist(userId: String, playlist: Playlist) {
        if (!canAccessCloud(userId)) return
        val fs = firestore ?: return
        try {
            val data = hashMapOf(
                "id" to playlist.id,
                "name" to playlist.name,
                "description" to playlist.description,
                "createdAt" to playlist.createdAt,
                "songCount" to playlist.songCount,
                "coverUri" to playlist.coverUri,
                "lastUpdated" to System.currentTimeMillis()
            )
            fs.collection(USERS_COLLECTION)
                .document(userId)
                .collection(PLAYLISTS_COLLECTION)
                .document(playlist.id.toString())
                .set(data, SetOptions.merge())
                .await()
            Log.d(TAG, "Synced playlist to Firestore: ${playlist.name}")
        } catch (e: Exception) {
            Log.w(TAG, "Error syncing playlist to Firestore", e)
        }
    }

    /**
     * Deletes a playlist from Firestore
     */
    suspend fun deletePlaylist(userId: String, playlistId: Long) {
        if (!canAccessCloud(userId)) return
        val fs = firestore ?: return
        try {
            fs.collection(USERS_COLLECTION)
                .document(userId)
                .collection(PLAYLISTS_COLLECTION)
                .document(playlistId.toString())
                .delete()
                .await()
            Log.d(TAG, "Deleted playlist from Firestore: $playlistId")
        } catch (e: Exception) {
            Log.w(TAG, "Error deleting playlist from Firestore", e)
        }
    }

    /**
     * Records playback telemetry to Firestore
     */
    suspend fun recordPlaybackStats(userId: String, songId: Long, songTitle: String) {
        if (!canAccessCloud(userId)) return
        val fs = firestore ?: return
        try {
            val statsRef = fs.collection(USERS_COLLECTION)
                .document(userId)
                .collection(STATS_COLLECTION)
                .document("playback_history")

            fs.runTransaction { transaction ->
                val snapshot = transaction.get(statsRef)
                val currentCount = snapshot.getLong("totalPlays") ?: 0L
                val historyList = (snapshot.get("recentPlays") as? List<*>) ?: emptyList<Any>()

                val newEntry = hashMapOf(
                    "songId" to songId,
                    "title" to songTitle,
                    "playedAt" to System.currentTimeMillis()
                )
                val updatedList = (listOf(newEntry) + historyList).take(50)

                transaction.set(
                    statsRef,
                    hashMapOf(
                        "totalPlays" to (currentCount + 1),
                        "lastPlayedTimestamp" to System.currentTimeMillis(),
                        "recentPlays" to updatedList
                    ),
                    SetOptions.merge()
                )
            }.await()
        } catch (e: Exception) {
            Log.w(TAG, "Error recording playback stats in Firestore", e)
        }
    }

    /**
     * Observes real-time remote user profile from Firestore
     */
    fun observeUserProfile(userId: String): Flow<UserProfile?> = callbackFlow {
        val fs = firestore
        if (fs == null || !canAccessCloud(userId)) {
            trySend(null)
            close()
            return@callbackFlow
        }

        try {
            val listener = fs.collection(USERS_COLLECTION)
                .document(userId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "Listen failed for user profile", error)
                        return@addSnapshotListener
                    }
                    if (snapshot != null && snapshot.exists()) {
                        val profile = UserProfile(
                            id = snapshot.getString("id") ?: userId,
                            displayName = snapshot.getString("displayName") ?: "مستخدم Google",
                            email = snapshot.getString("email") ?: "",
                            avatarUri = snapshot.getString("avatarUri"),
                            isSignedIn = snapshot.getBoolean("isSignedIn") ?: true,
                            isGoogleUser = snapshot.getBoolean("isGoogleUser") ?: true,
                            hasCompletedOnboarding = snapshot.getBoolean("hasCompletedOnboarding") ?: true
                        )
                        trySend(profile)
                    }
                }

            awaitClose { listener.remove() }
        } catch (e: Exception) {
            trySend(null)
            close()
        }
    }

    /**
     * FIX 2 — Strict Device-First Cloud Sync:
     * NEVER dumps old un-downloaded cloud track rows (`users/{uid}/library` or `users/{uid}/favorites`)
     * into the user's local Library or Downloads!
     * Only restores:
     * 1) Favorite flags onto tracks that ALREADY physically exist on this device,
     * 2) User playlists metadata (`users/{uid}/playlists`).
     */
    suspend fun restoreUserDataFromCloud(userId: String, repository: MusicRepository) {
        if (!canAccessCloud(userId)) return
        val fs = firestore ?: return
        try {
            val deletedList = repository.getDeletedSongsOnce()
            val onDeviceSongs = repository.getAllSongsOnce()

            // 1. Apply remote favorite flags ONLY to songs physically present on THIS device
            val favoritesSnapshot = fs.collection(USERS_COLLECTION)
                .document(userId)
                .collection(FAVORITES_COLLECTION)
                .get()
                .await()

            for (doc in favoritesSnapshot.documents) {
                val rawTitle = doc.getString("title") ?: continue
                val rawArtist = doc.getString("artist") ?: "فنان غير معروف"
                val sourceUrl = doc.getString("sourceUrl")
                val norm = com.example.util.ArtistNormalizer.normalizeTrack(rawTitle, rawArtist)

                if (repository.matchesDeletedList(sourceUrl, sourceUrl, norm.cleanTitle, norm.displayArtist, deletedList)) {
                    runCatching { doc.reference.delete().await() }
                    continue
                }

                val localMatch = onDeviceSongs.find {
                    (sourceUrl != null && sourceUrl.isNotBlank() && it.sourceUrl == sourceUrl) ||
                        (com.example.download.AudioDownloadManager.isSameTitle(it.title, norm.cleanTitle) &&
                            com.example.util.ArtistNormalizer.isSameArtist(it.artist, norm.displayArtist))
                }
                if (localMatch != null && !localMatch.isFavorite) {
                    repository.toggleFavorite(localMatch.id, false)
                }
            }

            // 2. Restore remote playlists metadata (NO ghost tracks inserted!)
            val playlistsSnapshot = fs.collection(USERS_COLLECTION)
                .document(userId)
                .collection(PLAYLISTS_COLLECTION)
                .get()
                .await()

            val existingPlaylists = repository.playlists.first()
            for (doc in playlistsSnapshot.documents) {
                val name = doc.getString("name") ?: continue
                val description = doc.getString("description") ?: ""
                if (existingPlaylists.none { it.name.equals(name, ignoreCase = true) }) {
                    repository.createPlaylist(name, description)
                }
            }
            // 3. Restore followed artists (preserving avatarUrl & genre)
            val artistsSnapshot = fs.collection(USERS_COLLECTION)
                .document(userId)
                .collection(ARTISTS_COLLECTION)
                .get()
                .await()

            for (doc in artistsSnapshot.documents) {
                val artistName = doc.getString("artistName")?.takeIf { it.isNotBlank() } ?: continue
                val avatarUrl = doc.getString("avatarUrl").orEmpty()
                val genre = doc.getString("genre").orEmpty()
                val followedAt = doc.getLong("followedAt") ?: System.currentTimeMillis()
                repository.upsertFollowedArtistFromCloud(
                    artistName = artistName,
                    avatarUrl = avatarUrl,
                    genre = genre,
                    userId = userId,
                    followedAt = followedAt
                )
            }
            Log.d(TAG, "Synced profile/playlists/artists/on-device favorites for user $userId (zero ghost tracks imported)")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to sync cloud metadata from Firestore", e)
        }
    }

    /**
     * Permanently deletes ALL old/ghost cloud track rows under `users/{userId}/library`
     * and any un-downloaded legacy rows under `users/{userId}/favorites` for the authenticated user.
     */
    suspend fun clearOldCloudLibrary(
        userId: String,
        onDeviceSongs: List<Song> = emptyList()
    ): Result<Int> {
        if (!canAccessCloud(userId)) {
            return Result.failure(IllegalStateException("Not signed in"))
        }
        val fs = firestore ?: return Result.failure(IllegalStateException("Cloud unavailable"))
        return try {
            var deletedCount = 0

            // 1. Purge ALL legacy track records in `users/{uid}/library`
            val librarySnap = fs.collection(USERS_COLLECTION)
                .document(userId)
                .collection(LIBRARY_COLLECTION)
                .get()
                .await()
            for (doc in librarySnap.documents) {
                runCatching {
                    doc.reference.delete().await()
                    deletedCount++
                }
            }

            // 2. Purge any un-downloaded ghost rows in `users/{uid}/favorites` not present on this device
            val favSnap = fs.collection(USERS_COLLECTION)
                .document(userId)
                .collection(FAVORITES_COLLECTION)
                .get()
                .await()
            for (doc in favSnap.documents) {
                val docSource = doc.getString("sourceUrl")
                val docTitle = doc.getString("title")
                val docArtist = doc.getString("artist")
                val existsLocally = onDeviceSongs.any { song ->
                    (!docSource.isNullOrBlank() && song.sourceUrl.equals(docSource, ignoreCase = true)) ||
                        (com.example.download.AudioDownloadManager.isSameTitle(song.title, docTitle) &&
                            com.example.util.ArtistNormalizer.isSameArtist(song.artist, docArtist))
                }
                if (!existsLocally) {
                    runCatching {
                        doc.reference.delete().await()
                        deletedCount++
                    }
                }
            }

            Log.i(TAG, "Cleared $deletedCount old cloud track docs for user $userId")
            Result.success(deletedCount)
        } catch (e: Exception) {
            Log.w(TAG, "Failed clearing old cloud library for user $userId", e)
            Result.failure(e)
        }
    }

    /**
     * Synchronizes artist follow status & resolved YouTube avatar to Firestore (/users/{userId}/artists/{artistId})
     */
    suspend fun syncFollowedArtist(
        userId: String,
        artistName: String,
        isFollowed: Boolean,
        avatarUrl: String = "",
        genre: String = ""
    ) {
        if (!canAccessCloud(userId)) return
        val fs = firestore ?: return
        try {
            val norm = com.example.util.ArtistNormalizer.normalizeArtist(artistName)
            val docId = norm.canonicalId.ifBlank { artistName.trim().replace("/", "_") }
            val docRef = fs.collection(USERS_COLLECTION)
                .document(userId)
                .collection(ARTISTS_COLLECTION)
                .document(docId)

            if (isFollowed) {
                val data = hashMapOf(
                    "artistName" to norm.displayName.ifBlank { artistName.trim() },
                    "normalizedName" to norm.canonicalId,
                    "avatarUrl" to avatarUrl,
                    "genre" to genre,
                    "followedAt" to System.currentTimeMillis()
                )
                docRef.set(data, SetOptions.merge()).await()
            } else {
                docRef.delete().await()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error syncing followed artist", e)
        }
    }

    suspend fun updateFollowedArtistAvatar(userId: String, artistName: String, avatarUrl: String) {
        if (!canAccessCloud(userId) || avatarUrl.isBlank()) return
        val fs = firestore ?: return
        try {
            val norm = com.example.util.ArtistNormalizer.normalizeArtist(artistName)
            val docId = norm.canonicalId.ifBlank { artistName.trim().replace("/", "_") }
            val docRef = fs.collection(USERS_COLLECTION)
                .document(userId)
                .collection(ARTISTS_COLLECTION)
                .document(docId)
            val snapshot = docRef.get().await()
            if (snapshot.exists()) {
                docRef.set(hashMapOf("avatarUrl" to avatarUrl), SetOptions.merge()).await()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error updating followed artist avatar", e)
        }
    }
}
