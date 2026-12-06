package com.example.data.repository

import com.example.data.db.AppDatabase
import com.example.data.db.DeletedSongEntity
import com.example.data.db.FollowedArtistEntity
import com.example.data.db.PlaylistEntity
import com.example.data.db.PlaylistSongCrossRef
import com.example.data.db.SongEntity
import com.example.model.Playlist
import com.example.model.Song
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class MusicRepository(private val database: AppDatabase) {

    private val songDao = database.songDao()
    private val playlistDao = database.playlistDao()
    private val followedArtistDao = database.followedArtistDao()
    private val deletedSongDao = database.deletedSongDao()

    val allSongs: Flow<List<Song>> = songDao.getAllSongs().map { list -> list.map { it.toModel() } }
    val favoriteSongs: Flow<List<Song>> = songDao.getFavoriteSongs().map { list -> list.map { it.toModel() } }
    val downloadedSongs: Flow<List<Song>> = songDao.getDownloadedSongs().map { list -> list.map { it.toModel() } }
    val recentlyPlayed: Flow<List<Song>> = songDao.getRecentlyPlayed().map { list -> list.map { it.toModel() } }
    val recentlyAdded: Flow<List<Song>> = songDao.getRecentlyAdded().map { list -> list.map { it.toModel() } }

    val playlists: Flow<List<Playlist>> = playlistDao.getAllPlaylists().map { list ->
        list.map { entity ->
            Playlist(
                id = entity.id,
                name = entity.name,
                description = entity.description,
                createdAt = entity.createdAt,
                songCount = playlistDao.getSongCountForPlaylist(entity.id),
                coverUri = entity.coverUri
            )
        }
    }

    val followedArtists: Flow<List<FollowedArtistEntity>> = followedArtistDao.getAllFollowedArtists()
    val deletedSongs: Flow<List<DeletedSongEntity>> = deletedSongDao.getAllDeleted()
    val deletedSongsCount: Flow<Int> = deletedSongDao.getDeletedCount()

    suspend fun getAllSongsOnce(): List<Song> = songDao.getAllSongsOnce().map { it.toModel() }

    suspend fun getDeletedSongsOnce(): List<DeletedSongEntity> = deletedSongDao.getAllDeletedOnce()

    suspend fun getSongById(songId: Long): Song? = songDao.getSongById(songId)?.toModel()

    suspend fun insertSong(song: Song): Long = songDao.insertSong(song.toEntity())

    suspend fun insertSongs(songs: List<Song>): List<Long> = songDao.insertSongs(songs.map { it.toEntity() })

    suspend fun updateSong(song: Song) = songDao.updateSong(song.toEntity())

    suspend fun deleteSong(song: Song) {
        val allExisting = songDao.getAllSongsOnce()
        val targetYtId = com.example.download.AudioDownloadManager.extractYouTubeId(song.sourceUrl)
        val normTargetUri = song.localUri.removePrefix("file://").trim()

        // Remove the song AND any duplicate rows representing the same track across Room + playlist refs
        val matchingIds = mutableSetOf<Long>()
        if (song.id > 0L) matchingIds.add(song.id)
        for (entity in allExisting) {
            val sameUri = normTargetUri.isNotBlank() && entity.localUri.removePrefix("file://").trim().equals(normTargetUri, ignoreCase = true)
            val entityYtId = com.example.download.AudioDownloadManager.extractYouTubeId(entity.sourceUrl)
            val sameSource = !song.sourceUrl.isNullOrBlank() && (
                entity.sourceUrl.equals(song.sourceUrl, ignoreCase = true) ||
                    (targetYtId != null && targetYtId == entityYtId)
                )
            val sameMeta = com.example.download.AudioDownloadManager.isSameTitle(entity.title, song.title) &&
                com.example.util.ArtistNormalizer.isSameArtist(entity.artist, song.artist)
            if (sameUri || sameSource || sameMeta) {
                matchingIds.add(entity.id)
            }
        }
        for (id in matchingIds) {
            playlistDao.deleteRefsForSong(id)
            songDao.deleteSongById(id)
        }

        // Persist in deleted_songs blocklist so scanners and cloud restores NEVER resurrect this track
        val existingDeleted = deletedSongDao.getAllDeletedOnce()
        if (!matchesDeletedList(song.localUri, song.sourceUrl, song.title, song.artist, existingDeleted)) {
            deletedSongDao.insertDeleted(
                DeletedSongEntity(
                    localUri = normTargetUri,
                    title = song.title.trim(),
                    artist = song.artist.trim(),
                    sourceUrl = song.sourceUrl?.trim()?.ifBlank { null }
                )
            )
        }
    }

    suspend fun deleteCorruptSongWithoutBlocking(songId: Long) {
        if (songId > 0L) {
            playlistDao.deleteRefsForSong(songId)
            songDao.deleteSongById(songId)
        }
    }

    suspend fun isSongDeleted(
        localUri: String? = null,
        sourceUrl: String? = null,
        title: String? = null,
        artist: String? = null,
        cachedDeletedList: List<DeletedSongEntity>? = null
    ): Boolean {
        val list = cachedDeletedList ?: deletedSongDao.getAllDeletedOnce()
        return matchesDeletedList(localUri, sourceUrl, title, artist, list)
    }

    fun matchesDeletedList(
        localUri: String?,
        sourceUrl: String?,
        title: String?,
        artist: String?,
        deletedList: List<DeletedSongEntity>
    ): Boolean {
        if (deletedList.isEmpty()) return false
        val cleanUri = localUri?.removePrefix("file://")?.trim().orEmpty()
        val cleanSource = sourceUrl?.trim().orEmpty()
        val ytId = com.example.download.AudioDownloadManager.extractYouTubeId(cleanSource.ifBlank { cleanUri })
        val cleanTitle = title?.trim().orEmpty()
        val cleanArtist = artist?.trim().orEmpty()

        for (del in deletedList) {
            val delUri = del.localUri.removePrefix("file://").trim()
            if (cleanUri.isNotBlank() && delUri.isNotBlank() && cleanUri.equals(delUri, ignoreCase = true)) {
                return true
            }
            val delSource = del.sourceUrl?.trim().orEmpty()
            if (cleanSource.isNotBlank() && delSource.isNotBlank() && cleanSource.equals(delSource, ignoreCase = true)) {
                return true
            }
            if (ytId != null) {
                val delYt = com.example.download.AudioDownloadManager.extractYouTubeId(delSource.ifBlank { delUri })
                if (delYt != null && delYt == ytId) return true
            }
            if (cleanTitle.isNotBlank() && com.example.download.AudioDownloadManager.isSameTitle(cleanTitle, del.title)) {
                val artistMatches = com.example.util.ArtistNormalizer.isSameArtist(cleanArtist, del.artist) ||
                    com.example.util.ArtistNormalizer.isUnknownArtist(cleanArtist) ||
                    com.example.util.ArtistNormalizer.isUnknownArtist(del.artist)
                if (artistMatches) return true
            }
        }
        return false
    }

    /**
     * Removes ONLY a specific track from the deleted blocklist when the user explicitly
     * re-downloads or imports that exact track.
     */
    suspend fun removeDeletedRecordFor(
        localUri: String? = null,
        sourceUrl: String? = null,
        title: String? = null,
        artist: String? = null
    ) {
        val allDeleted = deletedSongDao.getAllDeletedOnce()
        for (del in allDeleted) {
            if (matchesDeletedList(localUri, sourceUrl, title, artist, listOf(del))) {
                deletedSongDao.deleteById(del.id)
            }
        }
    }

    /**
     * Clears ALL user-scoped Room tables atomically on Sign Out or Account Switch
     * so another user NEVER sees leftover songs, playlists, follows, or deletion entries.
     */
    suspend fun clearAllUserLocalData() {
        playlistDao.clearAllPlaylistRefs()
        playlistDao.clearAllPlaylists()
        songDao.clearAll()
        followedArtistDao.clearAll()
        deletedSongDao.clearAll()
    }

    suspend fun toggleFavorite(songId: Long, currentFavorite: Boolean) {
        songDao.setFavorite(songId, !currentFavorite)
    }

    suspend fun recordPlayback(songId: Long) {
        if (songId > 0L) {
            songDao.recordPlayback(songId, System.currentTimeMillis())
        }
    }

    suspend fun findExistingSong(
        localUri: String? = null,
        sourceUrl: String? = null,
        title: String? = null,
        artist: String? = null
    ): Song? {
        if (!localUri.isNullOrBlank()) {
            songDao.findByLocalUri(localUri)?.let { return it.toModel() }
        }
        if (!sourceUrl.isNullOrBlank()) {
            songDao.findBySourceUrl(sourceUrl)?.let { return it.toModel() }
            val targetYt = com.example.download.AudioDownloadManager.extractYouTubeId(sourceUrl)
            if (targetYt != null) {
                songDao.getAllSongsOnce().firstOrNull {
                    com.example.download.AudioDownloadManager.extractYouTubeId(it.sourceUrl) == targetYt
                }?.let { return it.toModel() }
            }
        }
        if (!title.isNullOrBlank() && !artist.isNullOrBlank()) {
            songDao.findByTitleAndArtist(title, artist)?.let { return it.toModel() }
        }
        return null
    }

    suspend fun cleanupDuplicateSongs() {
        val all = songDao.getAllSongsOnce()
        val seenKeys = mutableSetOf<String>()
        for (entity in all) {
            val key = when {
                entity.localUri.isNotBlank() -> "uri:${entity.localUri.lowercase()}"
                !entity.sourceUrl.isNullOrBlank() -> "src:${entity.sourceUrl.lowercase()}"
                else -> "meta:${entity.title.lowercase().trim()}|${entity.artist.lowercase().trim()}"
            }
            if (!seenKeys.add(key)) {
                songDao.deleteSongById(entity.id)
            }
        }
    }

    suspend fun clearDeletionRegistry() {
        deletedSongDao.clearAll()
    }

    suspend fun toggleFollowArtist(
        artistName: String,
        avatarUrl: String = "",
        genre: String = "",
        userId: String = ""
    ): Boolean {
        val norm = com.example.util.ArtistNormalizer.normalizeArtist(artistName)
        val canonicalDisplay = norm.displayName
        val allFollowed = followedArtistDao.getAllFollowedArtistsOnce()
        val matching = allFollowed.filter {
            com.example.util.ArtistNormalizer.isSameArtist(it.artistName, canonicalDisplay) ||
                it.artistName.equals(artistName.trim(), ignoreCase = true)
        }
        return if (matching.isNotEmpty()) {
            matching.forEach { followedArtistDao.deleteArtist(it.artistName) }
            false
        } else {
            followedArtistDao.insertArtist(
                FollowedArtistEntity(
                    artistName = canonicalDisplay,
                    avatarUrl = avatarUrl,
                    genre = genre,
                    userId = userId,
                    followedAt = System.currentTimeMillis()
                )
            )
            true
        }
    }

    suspend fun normalizeAndDeduplicateFollowedArtists() {
        val all = followedArtistDao.getAllFollowedArtistsOnce()
        val seenCanonical = mutableMapOf<String, FollowedArtistEntity>()
        for (entity in all) {
            val norm = com.example.util.ArtistNormalizer.normalizeArtist(entity.artistName)
            val existing = seenCanonical[norm.canonicalId]
            if (existing == null) {
                val updated = entity.copy(artistName = norm.displayName)
                seenCanonical[norm.canonicalId] = updated
                if (entity.artistName != norm.displayName) {
                    followedArtistDao.deleteArtist(entity.artistName)
                    followedArtistDao.insertArtist(updated)
                }
            } else {
                // Duplicate bilingual/variant entry -> merge avatar if needed & delete duplicate
                if (existing.avatarUrl.isBlank() && entity.avatarUrl.isNotBlank()) {
                    followedArtistDao.updateAvatar(existing.artistName, entity.avatarUrl)
                }
                followedArtistDao.deleteArtist(entity.artistName)
            }
        }
    }

    suspend fun upsertFollowedArtistFromCloud(
        artistName: String,
        avatarUrl: String,
        genre: String,
        userId: String,
        followedAt: Long
    ) {
        val norm = com.example.util.ArtistNormalizer.normalizeArtist(artistName)
        val canonicalDisplay = norm.displayName.ifBlank { artistName.trim() }
        if (canonicalDisplay.isBlank()) return
        val existing = followedArtistDao.getAllFollowedArtistsOnce().firstOrNull {
            com.example.util.ArtistNormalizer.canonicalArtistId(it.artistName) == norm.canonicalId
        }
        if (existing == null) {
            followedArtistDao.insertArtist(
                FollowedArtistEntity(
                    artistName = canonicalDisplay,
                    avatarUrl = com.example.util.ArtistImageResolver.normalizeAvatarUrl(avatarUrl),
                    genre = genre,
                    userId = userId,
                    followedAt = if (followedAt > 0L) followedAt else System.currentTimeMillis()
                )
            )
        } else {
            val cleanAvatar = com.example.util.ArtistImageResolver.normalizeAvatarUrl(avatarUrl)
            if (cleanAvatar.isNotBlank() && (existing.avatarUrl.isBlank() || existing.avatarUrl.contains("unsplash.com"))) {
                followedArtistDao.updateAvatar(existing.artistName, cleanAvatar)
            }
        }
    }

    suspend fun updateFollowedArtistAvatar(artistName: String, avatarUrl: String) {
        val cleanAvatar = com.example.util.ArtistImageResolver.normalizeAvatarUrl(avatarUrl)
        if (cleanAvatar.isBlank()) return
        val targetCanon = com.example.util.ArtistNormalizer.canonicalArtistId(artistName)
        val match = followedArtistDao.getAllFollowedArtistsOnce().firstOrNull {
            com.example.util.ArtistNormalizer.canonicalArtistId(it.artistName) == targetCanon
        }
        if (match != null) {
            followedArtistDao.updateAvatar(match.artistName, cleanAvatar)
        } else {
            followedArtistDao.updateAvatar(artistName, cleanAvatar)
        }
    }

    fun isArtistFollowed(artistName: String): Flow<Boolean> = followedArtistDao.isArtistFollowed(artistName)

    suspend fun createPlaylist(name: String, description: String = ""): Long {
        return playlistDao.insertPlaylist(
            PlaylistEntity(
                name = name,
                description = description,
                createdAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun deletePlaylist(playlistId: Long) {
        playlistDao.clearPlaylistSongs(playlistId)
        playlistDao.deletePlaylist(playlistId)
    }

    suspend fun addSongToPlaylist(playlistId: Long, songId: Long) {
        playlistDao.addSongToPlaylist(PlaylistSongCrossRef(playlistId = playlistId, songId = songId))
    }

    suspend fun removeSongFromPlaylist(playlistId: Long, songId: Long) {
        playlistDao.removeSongFromPlaylist(playlistId, songId)
    }

    fun getSongsForPlaylist(playlistId: Long): Flow<List<Song>> {
        return playlistDao.getSongsForPlaylist(playlistId).map { list -> list.map { it.toModel() } }
    }

    private fun SongEntity.toModel(): Song = Song(
        id = id,
        title = title,
        artist = artist,
        album = album,
        duration = durationMs,
        durationMs = durationMs,
        streamUrl = sourceUrl,
        artworkUrl = coverUri,
        coverUri = coverUri,
        localFilePath = localUri.ifBlank { null },
        localUri = localUri,
        isDownloaded = isDownloaded,
        sourceUrl = sourceUrl,
        isFavorite = isFavorite,
        playCount = playCount,
        lastPlayedTimestamp = lastPlayedTimestamp,
        addedDate = addedDate,
        fileSize = fileSize
    )

    private fun Song.toEntity(): SongEntity = SongEntity(
        id = id,
        localUri = localUri.ifBlank { localFilePath ?: "" },
        title = title,
        artist = artist,
        album = album,
        durationMs = if (durationMs > 0L) durationMs else duration,
        coverUri = coverUri ?: artworkUrl,
        isDownloaded = isDownloaded,
        sourceUrl = sourceUrl ?: streamUrl,
        isFavorite = isFavorite,
        playCount = playCount,
        lastPlayedTimestamp = lastPlayedTimestamp,
        addedDate = addedDate,
        fileSize = fileSize
    )
}
